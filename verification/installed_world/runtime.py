"""Qualify the exact optional Cubature adapter in isolated installed SRG runs."""
from __future__ import annotations

import argparse
from copy import deepcopy
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "verification"))
from evidence_inputs import source_inputs, source_digest
from platform_target import held, load_target, resolve_jdk, target_identity, verify_jdk, validate_classfile
from installed import runtime as base

RUNS = ROOT / "run/installed-world"
# The Cubature of the adapter's native qualification: the set holds it for OrthLib, by commit and SHA-256.
CUBATURE_HOLD = "cubature:mod@orthlib"
ROLES = {"orthlib", "probe", "worldProbe", "adapter", "cubature"}
read, write, digest, describe = base.read, base.write, base.digest, base.describe
verify_record, source_path = base.verify_record, base.source_path


def cubature() -> dict:
    """The held Cubature's commit, SHA-256 and file name, read from the set this checkout builds from."""
    return held(ROOT, CUBATURE_HOLD, "mod")


def run_path(run_id: str) -> Path:
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]{0,79}", run_id):
        raise ValueError("Run identifier must be a simple fresh name")
    path = (RUNS / run_id).resolve()
    if path.parent != RUNS.resolve():
        raise ValueError("Run escapes the project-owned world qualification root")
    return path


def profile() -> dict:
    result = read(Path(__file__).with_name("profile.json"))
    if result.get("schema") != 1 or result.get("name") != "world" or result.get("enabled") is not True:
        raise ValueError("World acceptance profile is not ready")
    for side in ("server", "client"):
        checks = result.get(side + "Checks")
        if (not isinstance(checks, list) or not checks or len(checks) > 100 or len(checks) != len(set(checks))
                or any(not re.fullmatch(r"world_[a-z0-9_]+", name) for name in checks)):
            raise ValueError("World acceptance check inventory is incomplete")
        windows = result.get(side + "Windows")
        if (not isinstance(windows, list) or not windows or len(windows) > 64 or len(windows) != len(set(windows))
                or any(not re.fullmatch(r"[a-z][A-Za-z0-9]+", name) for name in windows)):
            raise ValueError("World acceptance counter-window inventory is incomplete")
    return result


def inspect_artifact(path: Path, role: str, target: dict, version: str) -> dict:
    path = path.resolve(strict=True)
    if role not in ROLES or path.suffix != ".jar" or "-mcp" in path.stem.lower() or "userdev" in path.stem.lower():
        raise ValueError("Select an installable SRG artifact with a known world-fixture role")
    if role == "cubature":
        owner = cubature()
        if digest(path) != owner["sha256"]:
            raise ValueError(f"Cubature must match the exact current owner runtime the set holds ({CUBATURE_HOLD})")
        return {"role": role, "ownerCommit": owner["commit"], **describe(path)}
    with zipfile.ZipFile(path) as archive:
        names = archive.namelist()
        if len(names) != len(set(names)):
            raise ValueError("Candidate has duplicate archive entries")
        classes = {name: archive.read(name) for name in names if name.endswith(".class")}
        if not classes:
            raise ValueError("Candidate has no classes")
        for content in classes.values():
            validate_classfile(content, target)
        entrypoints = {"orthlib": "dev/orthlib/OrthLib.class",
                       "probe": "dev/orthlib/verification/platform/PlatformProbeMod.class",
                       "worldProbe": "dev/orthlib/verification/world/WorldProbeMod.class",
                       "adapter": "dev/orthlib/integration/cubature/CubatureObservations.class"}
        if entrypoints[role] not in classes:
            raise ValueError("Candidate entrypoint is absent for role " + role)
        if role == "worldProbe":
            service = "META-INF/services/dev.orthlib.verification.platform.PlatformClientExtension"
            if ("dev/orthlib/verification/world/WorldExtension.class" not in classes or service not in names
                    or archive.read(service).decode("utf-8").strip() != "dev.orthlib.verification.world.WorldExtension"):
                raise ValueError("World probe is missing its exact native client extension registration")
        if role == "orthlib":
            base.inspect_candidate(path, role, target)
            if any(name.startswith("dev/orthlib/integration/") for name in classes):
                raise ValueError("Optional integration leaked into the root artifact")
            if any(b"io/github/opencubicchunks/" in content for content in classes.values()):
                raise ValueError("Cubature dependency leaked into the root artifact")
        else:
            namespace = {"probe": "dev/orthlib/verification/platform/", "worldProbe": "dev/orthlib/verification/world/",
                         "adapter": "dev/orthlib/integration/cubature/"}[role]
            if any(not name.startswith(namespace) for name in classes):
                raise ValueError("Unrelated classes were embedded in " + role)
        if role in ("orthlib", "adapter"):
            attributes = dict(line.split(": ", 1) for line in archive.read("META-INF/MANIFEST.MF")
                              .decode("utf-8").replace("\r\n ", "").splitlines() if ": " in line)
            if (attributes.get("Implementation-Version") != version or attributes.get("OrthLib-Platform") != target_identity(ROOT, target)["sha256"]
                    or attributes.get("OrthLib-Java-Version") != "26" or attributes.get("ModType") != "CRL"):
                raise ValueError("Production artifact manifest differs from the exact current build")
        counterparts = [path.with_name(path.stem + "-mcp.jar")]
        if path.stem.endswith("-srg"):
            counterparts.append(path.with_name(path.stem.removesuffix("-srg") + ".jar"))
        if any(other.exists() and digest(other) == digest(path) for other in counterparts):
            raise ValueError("Installed artifact is identical to its development counterpart")
    return {"role": role, "classfileMajor": 70, "classfileMinor": 0, **describe(path)}


def prepare(args: argparse.Namespace) -> None:
    target, acceptance = load_target(ROOT), profile()
    identity = target_identity(ROOT, target)
    run = run_path(args.run_id)
    if run.exists():
        raise ValueError("Run already exists; select a fresh identifier")
    runtime_path = args.runtime.resolve(strict=True)
    runtime = read(runtime_path)
    if (runtime.get("schema") != 1 or runtime.get("userdev") is not False or runtime.get("target") != identity
            or runtime.get("mainClass") != base.MAIN_CLASS):
        raise ValueError("Runtime must be the admitted exact installed platform cache")
    if any(any(name in row.get("coordinate", "").lower() for name in ("cubature", "cubicchunks", "modularui"))
           for row in runtime["libraries"]):
        raise ValueError("Optional mods cannot be hidden in the shared loader classpath")
    runtime_inputs = base.immutable_runtime_inputs(runtime, args.scenario)
    for row in runtime_inputs:
        verify_record(row)
    jdk = resolve_jdk(target, args.java_home)
    version = next(line.split("=", 1)[1] for line in (ROOT / "gradle.properties").read_text().splitlines()
                   if line.startswith("mod_version="))
    candidates = [inspect_artifact(path, role, target, version) for role, path in (
        ("orthlib", args.candidate), ("probe", args.probe), ("worldProbe", args.world_probe),
        ("adapter", args.adapter), ("cubature", args.cubature))]
    if len({Path(row["path"]).name for row in candidates}) != len(candidates):
        raise ValueError("Candidate filenames collide")
    game, evidence = run / args.scenario, run / "evidence"
    (game / "mods").mkdir(parents=True)
    (game / "config").mkdir()
    evidence.mkdir()
    (run / "tmp").mkdir()
    (run / "home").mkdir()
    installed = [{"role": row["role"], **base.copy_verified(Path(row["path"]), game / "mods" / Path(row["path"]).name,
                  row["sha256"], row["bytes"])} for row in candidates]
    early = game / "config/forge_early.cfg"
    early.write_text("# OrthLib isolated world provider fixture\ngeneral {\n    B:DISABLE_PATCH_MOD_CHECK=true\n}\n", encoding="utf-8")
    configuration = [describe(early)]
    if args.scenario == "server":
        properties = game / "server.properties"
        properties.write_text("server-ip=127.0.0.1\nserver-port=0\nonline-mode=false\nmax-players=1\n"
            "level-name=world\nlevel-seed=472026\nlevel-type=orthlib_world\nspawn-protection=0\nview-distance=2\n"
            "allow-nether=false\ngenerate-structures=false\nenable-rcon=false\nenable-query=false\n", encoding="utf-8")
        eula = game / "eula.txt"
        eula.write_text("# Fresh isolated OrthLib world qualification\neula=" +
                        ("true" if args.eula_authorization else "false") + "\n", encoding="utf-8")
        configuration += [describe(properties), describe(eula)]
        if args.eula_authorization:
            authorization = evidence / "eula-authorization.json"
            write(authorization, {"scope": "Fresh OrthLib isolated test server only", "runId": args.run_id,
                  "authorization": args.eula_authorization, "recordedAtUtc": base.now()}, exclusive=True)
            configuration.append(describe(authorization))
    else:
        options = game / "options.txt"
        options.write_text("fullscreen:false\nenableVsync:false\nrenderDistance:2\nmaxFps:60\nfboEnable:true\n", encoding="utf-8")
        configuration.append(describe(options))
    sources = source_inputs(ROOT)
    archive_path = evidence / "source-snapshot.zip"
    with zipfile.ZipFile(archive_path, "x", zipfile.ZIP_DEFLATED) as archive:
        for relative, expected in sources.items():
            content = (ROOT / relative).read_bytes()
            if hashlib.sha256(content).hexdigest() != expected:
                raise ValueError("Source changed while preserving candidate")
            archive.writestr(relative, content)
    libraries = list(runtime["libraries"])
    if args.scenario == "server":
        libraries = [row for row in libraries if row["coordinate"] != "com.mojang:minecraft:1.12.2:client"]
        libraries.append(runtime["serverVanilla"])
    fingerprint = source_digest({"source": sources, "target": identity, "scenario": args.scenario,
        "installed": installed, "runtime": describe(runtime_path), "configuration": configuration, "profile": acceptance})
    bootstrap = "official-cleanroom-foundation-" + args.scenario
    props = {"enabled": "true", "runId": args.run_id, "scenario": args.scenario, "targetId": target["id"],
        "targetSha256": identity["sha256"], "output": str(evidence), "runRoot": str(run), "inputFingerprint": fingerprint,
        "mapping": "SRG", "bootstrap": bootstrap, "expectedJavaMajor": "26", "expectedJavaRuntime": target["java"]["runtimeVersion"],
        "expectedJavaVendor": target["java"]["vendor"], "expectedCleanroom": target["cleanroom"]["version"],
        "expectedLwjgl": target["lwjgl"]["version"], "exit": "true", "extensions": "world" if args.scenario == "client" else ""}
    vm = ["-Xms256M", "-Xmx2G", "-Dfile.encoding=UTF-8", "-Duser.language=en", "-Duser.country=US",
        "--enable-native-access=ALL-UNNAMED", "--add-opens=java.base/java.lang=ALL-UNNAMED",
        "--add-opens=java.base/java.lang.reflect=ALL-UNNAMED", "--add-opens=java.base/jdk.internal.loader=ALL-UNNAMED",
        "--add-opens=java.base/jdk.internal.reflect=ALL-UNNAMED", "-Djava.library.path=" + runtime["nativeDirectory"],
        "-Djava.io.tmpdir=" + str(run / "tmp"), "-Duser.home=" + str(run / "home"),
        "-Xlog:class+load=info:file=class-load.log:time,level,tags:filecount=0",
        "-Xlog:library=debug:file=native-libraries.log:time,level,tags:filecount=0",
        "--illegal-final-field-mutation=debug", "-Dorthlib.world.enabled=true"]
    vm += ["-Dorthlib.platform." + key + "=" + value for key, value in props.items()]
    if args.scenario == "server":
        vm += ["-Dterminal.jline=false", "-Dterminal.ansi=false"]
    vm += ["-cp", os.pathsep.join(row["path"] for row in libraries), base.MAIN_CLASS, "--gameDir", str(game),
        "--version", "OrthLib-W0-" + target["cleanroom"]["version"], "--tweakClass",
        "net.minecraftforge.fml.common.launcher.FMLServerTweaker" if args.scenario == "server" else "net.minecraftforge.fml.common.launcher.FMLTweaker"]
    vm += ["nogui"] if args.scenario == "server" else ["--username", "OrthLibProbe", "--uuid", "00000000000040008000000000000026",
        "--accessToken", "0", "--userType", "legacy", "--assetsDir", runtime["assetsDirectory"], "--assetIndex", runtime["assetIndex"],
        "--width", "960", "--height", "540", "--versionType", "Cleanroom"]
    arguments = evidence / "java.args"
    arguments.write_text("\n".join(base.quote_argument(value) for value in vm) + "\n", encoding="utf-8")
    plan = {"schema": 1, "profile": "W0-installed", "runId": args.run_id, "scenario": args.scenario, "state": "prepared",
        "createdAtUtc": base.now(), "target": identity, "acceptanceProfile": acceptance, "java": jdk, "version": version,
        "runtimeManifest": describe(runtime_path), "runtimeInputs": runtime_inputs, "sourceInputs": sources,
        "sourceArchive": describe(archive_path), "inputFingerprint": fingerprint, "candidateArtifacts": candidates,
        "installedArtifacts": installed, "configuration": configuration, "classpath": [describe(Path(row["path"])) for row in libraries],
        "argumentFile": describe(arguments), "gameDirectory": str(game), "bootstrap": bootstrap, "mapping": "SRG", "userdev": False,
        "eulaAuthorized": bool(args.eula_authorization) if args.scenario == "server" else None, "timeoutSeconds": args.timeout,
        "argv": [str(Path(jdk["home"]) / "bin/java.exe"), "@" + str(arguments)], "fullPackQualified": False,
        "connectedClientQualified": False, "humanVisualAcceptance": False}
    write(run / "launch.json", plan, exclusive=True)
    print(json.dumps({"state": "prepared", "scenario": args.scenario, "run": str(run), "eulaAuthorized": plan["eulaAuthorized"]}))


def verify_plan(run: Path, plan: dict, *, before_launch: bool) -> None:
    target = load_target(ROOT)
    if (plan.get("schema") != 1 or plan.get("profile") != "W0-installed" or plan.get("runId") != run.name
            or plan.get("scenario") not in ("client", "server") or plan.get("mapping") != "SRG" or plan.get("userdev") is not False
            or plan.get("target") != target_identity(ROOT, target) or plan.get("acceptanceProfile") != profile()
            or plan.get("bootstrap") != "official-cleanroom-foundation-" + plan["scenario"]):
        raise ValueError("World installed launch identity differs")
    if source_inputs(ROOT) != plan["sourceInputs"]:
        raise ValueError("Source changed since preparation")
    fingerprint = source_digest({"source": plan["sourceInputs"], "target": plan["target"], "scenario": plan["scenario"],
        "installed": plan["installedArtifacts"], "runtime": plan["runtimeManifest"], "configuration": plan["configuration"],
        "profile": plan["acceptanceProfile"]})
    if fingerprint != plan.get("inputFingerprint"):
        raise ValueError("Prepared input fingerprint does not describe the retained launch plan")
    if verify_jdk(Path(plan["java"]["home"]), target) != plan["java"]:
        raise ValueError("Pinned JDK changed since preparation")
    records = [plan["runtimeManifest"], plan["sourceArchive"], plan["argumentFile"], *plan["candidateArtifacts"],
        *plan["installedArtifacts"], *plan["runtimeInputs"], *plan["classpath"]]
    for row in records + (plan["configuration"] if before_launch else []):
        verify_record(row)
    game = Path(plan["gameDirectory"]).resolve()
    if game != run / plan["scenario"]:
        raise ValueError("Game directory escapes owned run")
    for inventory in (plan["candidateArtifacts"], plan["installedArtifacts"]):
        if len(inventory) != len(ROLES) or {row["role"] for row in inventory} != ROLES:
            raise ValueError("World artifact role inventory differs")
        if next(row["sha256"] for row in inventory if row["role"] == "cubature") != cubature()["sha256"]:
            raise ValueError("Cubature runtime identity differs")
    original = {row["role"]: row for row in plan["candidateArtifacts"]}
    if any(any(row[key] != original[row["role"]][key] for key in ("sha256", "bytes")) for row in plan["installedArtifacts"]):
        raise ValueError("Installed artifacts differ from the selected candidate bytes")
    if {str(path.resolve()) for path in (game / "mods").rglob("*.jar")} != {row["path"] for row in plan["installedArtifacts"]}:
        raise ValueError("Installed mod inventory changed")


def launch(args: argparse.Namespace) -> None:
    run = run_path(args.run_id)
    plan = read(run / "launch.json")
    if plan.get("state") != "prepared":
        raise ValueError("Only a fresh prepared run can launch")
    verify_plan(run, plan, before_launch=True)
    if plan["scenario"] == "server" and plan.get("eulaAuthorized") is not True:
        raise ValueError("Server launch requires an explicit recorded Minecraft EULA authorization")
    environment = os.environ.copy()
    for name in ("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS"):
        environment.pop(name, None)
    environment["JAVA_HOME"] = plan["java"]["home"]
    flags = subprocess.CREATE_NO_WINDOW | subprocess.CREATE_NEW_PROCESS_GROUP if os.name == "nt" else 0
    with (run / "process.log").open("xb") as log:
        process = subprocess.Popen(plan["argv"], cwd=plan["gameDirectory"], env=environment, stdout=log,
            stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL, creationflags=flags)
        plan.update(state="started", startedAtUtc=base.now(), launcherPid=process.pid)
        write(run / "launch.json", plan)
        print(json.dumps({"state": "started", "pid": process.pid, "run": str(run)}), flush=True)
        try:
            code = process.wait(timeout=plan["timeoutSeconds"])
        except subprocess.TimeoutExpired:
            if os.name == "nt":
                subprocess.run(["taskkill", "/PID", str(process.pid), "/T", "/F"], capture_output=True, check=False)
            else:
                process.kill()
            process.wait(timeout=30)
            plan.update(state="timed_out", endedAtUtc=base.now())
            write(run / "launch.json", plan)
            raise RuntimeError("World qualification timed out; evidence retained")
    plan.update(state="exited", launcherExitCode=code, endedAtUtc=base.now())
    write(run / "launch.json", plan)
    if code != 0:
        raise RuntimeError(f"Installed JVM exited unsuccessfully: {code}")
    print(json.dumps({"state": "exited", "code": code, "run": str(run)}))


def validate_world_observations(plan: dict, observed: dict) -> None:
    side = plan["scenario"]
    expected_provider = "io.github.opencubicchunks.cubicchunks.core." + (
        "server.CubeProviderServer" if side == "server" else "client.CubeProviderClient")
    if (observed.get("providerClass") != expected_provider or observed.get("cubicWorld") is not True
            or observed.get("domainMin") != -(1 << 30) or observed.get("domainMax") != 1 << 30):
        raise ValueError("Actual native world/provider/domain differs from the frozen fixture")
    installed = {row["role"]: Path(row["path"]).resolve() for row in plan["installedArtifacts"]}
    for role in ("orthlib", "adapter", "cubature", "worldProbe"):
        if source_path(observed.get("codeSources", {}).get(role)) != installed[role]:
            raise ValueError("World observation has an incorrect actual class source: " + role)
    for role, modid in (("orthlib", "orthlib"), ("adapter", "orthlib_cubature"), ("cubature", "cubicchunks"),
                        ("worldProbe", "orthlib_world_probe")):
        if source_path(observed.get("modSources", {}).get(modid)) != installed[role]:
            raise ValueError("World observation has an incorrect actual mod source: " + modid)
    windows = observed.get("counterWindows")
    expected_windows = set(plan["acceptanceProfile"][side + "Windows"])
    if (not isinstance(windows, list) or len(windows) != len(expected_windows)
            or {row.get("name") for row in windows if isinstance(row, dict)} != expected_windows):
        raise ValueError("No-load counter window inventory is incomplete or duplicated")
    for window in windows:
        before, after = window.get("before"), window.get("after")
        validate_counter_pair(before, after, side)
        if type(window.get("providerCalls")) is not int or not 0 <= window["providerCalls"] <= 52:
            raise ValueError("Native observation has invalid provider-call evidence")
        expected_calls = {"outside": 0, "budget": 0, "retiredWorld": 0, "complete52": 52, "middleGap": 5,
                          "lowerGap": 1, "queryUpGap": 5, "queryDownGap": 33}.get(window["name"], 1)
        if window["providerCalls"] != expected_calls:
            raise ValueError("Native observation has unexpected bounded provider work")
    if side == "client" and (observed.get("detachedWorldClient") is not True or observed.get("connectedWorld") is not False):
        raise ValueError("Client provider receipt overstates the detached-world qualification boundary")
    if side == "server" and not any(window["before"]["generateCube"] > 0 for window in windows):
        raise ValueError("The counting generator was never exercised by native fixture preparation")
    if side == "server" and observed.get("storageFormat") != "cubature:regions":
        raise ValueError("The native owner's cube storage is not cubature:regions")
    if side == "server":
        world_directory, working_directory = observed.get("worldDirectory"), observed.get("workingDirectory")
        if (not isinstance(world_directory, str) or not isinstance(working_directory, str)
                or not Path(world_directory).is_relative_to(Path(working_directory))):
            raise ValueError("The probe's saved world folder is not inside the isolated run's server folder")
    if side == "server":
        preparation = observed.get("preparationCounters", {})
        before, after = preparation.get("before"), preparation.get("after")
        names = {"storageReads", "storageReadMisses", "generateColumn", "generateCube", "populate"}
        cubes = observed.get("preparationCubes")
        if (not isinstance(before, dict) or not isinstance(after, dict) or set(before) != names or set(after) != names
                or any(type(row[name]) is not int or row[name] < 0 for row in (before, after) for name in names)
                or any(after[name] < before[name] for name in names)
                or type(cubes) is not int or cubes < 8):
            raise ValueError("Controlled native preparation has invalid counters or fewer than 8 cubes")
        # Each of the preparation's own cubes was generated, and read from the owner's storage and found missing, at least once.
        if (after["generateCube"] - before["generateCube"] < cubes or after["generateColumn"] <= before["generateColumn"]
                or after["storageReads"] - before["storageReads"] < cubes
                or after["storageReadMisses"] - before["storageReadMisses"] < cubes):
            raise ValueError("Controlled native preparation did not generate and read the owner's storage for each of its cubes")
        storage = observed.get("storageCounters", {})
        codecs = [storage.get("committedCodecBefore"), storage.get("committedCodecAfter")]
        if (set(storage) != {"committedRecordsBefore", "committedRecordsAfter", "committedCodecBefore", "committedCodecAfter"}
                or any(type(storage[key]) is not int or storage[key] < 0 for key in ("committedRecordsBefore", "committedRecordsAfter"))
                or any(not isinstance(row, dict) or set(row) != {"codec0", "codec1", "codec2"}
                       or any(type(value) is not int or value < 0 for value in row.values()) for row in codecs)
                # The codecs add up to the committed records, before and after the save.
                or sum(codecs[0].values()) != storage["committedRecordsBefore"]
                or sum(codecs[1].values()) != storage["committedRecordsAfter"]
                or storage["committedRecordsAfter"] - storage["committedRecordsBefore"] < cubes):
            raise ValueError("Controlled native preparation did not commit a record to the owner's cubature:regions storage for each of its cubes")
    seam = observed.get("publicSeamCounts", {})
    if (seam.get("cells") != 52 or seam.get("loadedLookups") != 104 or seam.get("forbiddenProviderCalls") != 0
            or not isinstance(seam.get("boundary"), str) or "facade" not in seam["boundary"]):
        raise ValueError("Separate counted public seam did not prove bounded loaded-only entrypoint selection")
    if side == "client":
        replacement = observed.get("replacementCounterWindows")
        if not isinstance(replacement, dict) or set(replacement) != {"unloaded", "replaced"}:
            raise ValueError("Native cube-replacement counter evidence is absent")
        for window in [*replacement.values(), observed.get("placeholderCounterWindow")]:
            if not isinstance(window, dict):
                raise ValueError("Native cube replacement/placeholder evidence is absent")
            validate_counter_pair(window.get("before"), window.get("after"), side)


def validate_counter_pair(before: dict, after: dict, side: str) -> None:
    names = {"storageReads", "storageReadMisses", "generateColumn", "generateCube", "populate", "cubeLoadEvents", "loadedCubeCount"}
    if (not isinstance(before, dict) or set(before) != names or before != after
            or any(type(value) is not int or value < (-1 if key == "loadedCubeCount" and side == "client" else 0)
                   for key, value in before.items())
            or (side == "client" and before["loadedCubeCount"] != -1)):
        raise ValueError("Native observation loaded/generated data or has invalid counter evidence")


def validate_receipts(plan: dict, platform: dict, world: dict | None, target: dict) -> None:
    side = plan["scenario"]
    acceptance = plan["acceptanceProfile"]
    world_checks = set(acceptance[side + "Checks"])
    base_checks = base.COMMON_CHECKS | (base.CLIENT_CHECKS if side == "client" else base.SERVER_CHECKS)
    expected_checks = base_checks | (world_checks if side == "client" else set())
    checks = platform.get("checks")
    if (not isinstance(checks, dict) or set(checks) != expected_checks
            or any(not isinstance(row, dict) or row.get("passed") is not True for row in checks.values())):
        raise ValueError("Platform/world assertion inventory is incomplete or failed")
    extensions = platform.get("observed", {}).get("extensions", [])
    if extensions != (["world"] if side == "client" else []):
        raise ValueError("Actual native fixture extension inventory differs")
    # Reuse every root platform check after independently validating the extension inventory above.
    root_plan = plan | {"profile": "platform", "installedArtifacts": [row for row in plan["installedArtifacts"]
        if row["role"] in ("orthlib", "probe")]}
    root_receipt = deepcopy(platform)
    root_receipt["checks"] = {key: value for key, value in checks.items() if key in base_checks}
    root_receipt["observed"]["extensions"] = []
    base.validate_receipt(root_plan, root_receipt, target)
    if side == "server":
        if (not isinstance(world, dict) or world.get("schema") != 1 or world.get("side") != "server"
                or world.get("runId") != plan["runId"] or world.get("inputFingerprint") != plan["inputFingerprint"]
                or world.get("platform") != plan["target"] or world.get("status") != "passed" or world.get("errors") != []
                or world.get("fullPackQualified") is not False):
            raise ValueError("World receipt is missing, failed, stale or from another prepared input")
        checks = world.get("checks")
        if (not isinstance(checks, dict) or set(checks) != world_checks
                or any(not isinstance(row, dict) or row.get("passed") is not True for row in checks.values())):
            raise ValueError("Server world assertion inventory is incomplete or failed")
        observed = world.get("observed", {})
        if (observed.get("pid") != plan["launcherPid"] or observed.get("deobfuscatedEnvironment") is not False
                or source_path(observed.get("workingDirectory")) != Path(plan["gameDirectory"]).resolve()):
            raise ValueError("Server world receipt is from another process/directory/mapping")
    else:
        if world is not None:
            raise ValueError("Client scenario must not contain a dedicated-server world receipt")
        observed = platform.get("observed", {}).get("extension_world", {})
    validate_world_observations(plan, observed)


def inspect_class_sources(path: Path, plan: dict, platform: dict, world: dict | None) -> dict:
    loaded = {}
    for name, source in re.findall(r"\[class,load\]\s+(\S+)\s+source:\s+([^\r\n]+)", path.read_text(encoding="utf-8", errors="replace")):
        loaded.setdefault(name, set()).add(source)
    world_observed = world["observed"] if world is not None else platform["observed"]["extension_world"]
    code_sources = platform["observed"]["codeSources"] | world_observed["codeSources"]
    required = {"dev.orthlib.OrthLib": "orthlib", "dev.orthlib.verification.platform.PlatformProbeMod": "probe",
        "dev.orthlib.verification.world.WorldProbeMod": "worldProbe",
        "dev.orthlib.integration.cubature.CubatureObservations": "adapter",
        "io.github.opencubicchunks.cubicchunks.api.world.ICubicWorld": "cubature",
        world_observed["providerClass"]: "cubature", "net.minecraftforge.fml.common.Loader": "cleanroom"}
    if plan["scenario"] == "client":
        required.update({"net.minecraft.client.Minecraft": "minecraftClient", "org.lwjgl.Version": "lwjgl"})
    actual = {}
    for name, role in required.items():
        sources = loaded.get(name, set())
        expected = source_path(code_sources.get(role))
        if not sources or {source_path(source) for source in sources} != {expected}:
            raise ValueError("Class log does not prove the actual installed source of " + name)
        actual[name] = str(expected)
    forbidden = [name for name in loaded if name.startswith(("com.cleanroommc.modularui.", "dev.orthlib.integration.mui."))]
    if plan["scenario"] == "server":
        forbidden += [name for name in loaded if name.startswith(("net.minecraft.client.", "dev.orthlib.client.", "org.lwjgl.opengl."))
            or name in ("dev.orthlib.verification.platform.PlatformProbeClient", "dev.orthlib.verification.world.WorldExtension")]
    if forbidden:
        raise ValueError("Native scenario loaded forbidden classes: " + ", ".join(sorted(set(forbidden))[:8]))
    return {"log": describe(path), "loadedClassCount": len(loaded), "actualSources": actual,
            "serverClientIsolation": plan["scenario"] == "server"}


def collect(args: argparse.Namespace) -> None:
    run = run_path(args.run_id)
    plan = read(run / "launch.json")
    if plan.get("state") != "exited" or plan.get("launcherExitCode") != 0:
        raise ValueError("Actual installed process did not exit successfully")
    verify_plan(run, plan, before_launch=False)
    evidence = run / "evidence"
    platform = read(evidence / "receipt.json")
    world_path = evidence / "world-receipt.json"
    world = read(world_path) if world_path.exists() else None
    validate_receipts(plan, platform, world, load_target(ROOT))
    game = Path(plan["gameDirectory"])
    classes = inspect_class_sources(game / "class-load.log", plan, platform, world)
    runtime_sources = base.loaded_runtime_sources(plan, platform, run)
    natives = base.inspect_native_loads(game / "native-libraries.log", plan)
    process_log = base.inspect_runtime_log(run / "process.log")
    content = (run / "process.log").read_text(encoding="utf-8", errors="replace")
    process_log["knownOwnerMixinItemMapWarningPresent"] = "MixinItemMap" in content
    screenshots = []
    for relative in platform["screenshots"]:
        path = evidence / base.safe_relative(relative)
        data = path.read_bytes()
        if (len(data) < 24 or len(data) > 32 * 1024 * 1024 or data[:8] != b"\x89PNG\r\n\x1a\n"
                or data[12:16] != b"IHDR" or any(not 1 <= int.from_bytes(data[index:index + 4], "big") <= 16384 for index in (16, 20))):
            raise ValueError("Required platform screenshot is not a bounded PNG")
        screenshots.append(describe(path))
    result = {"schema": 1, "profile": "W0-installed", "status": "passed", "runId": run.name, "scenario": plan["scenario"],
        "collectedAtUtc": base.now(), "target": plan["target"], "inputFingerprint": plan["inputFingerprint"],
        "launch": describe(run / "launch.json"), "receipt": describe(evidence / "receipt.json"),
        "worldReceipt": describe(world_path) if world is not None else None, "log": process_log,
        "sourceArchive": plan["sourceArchive"], "candidateArtifacts": plan["candidateArtifacts"], "installedArtifacts": plan["installedArtifacts"],
        "runtimeManifest": plan["runtimeManifest"], "observedRuntimeSources": runtime_sources,
        "classLoads": classes, "nativeLoads": natives, "screenshots": screenshots,
        "assertions": len(platform["checks"]) + (len(world["checks"]) if world is not None else 0),
        "testedArtifactMapping": "Installed SRG artifacts via official Cleanroom Foundation bootstrap",
        "nativeProviderRuntimeQualified": True, "connectedClientQualified": False, "fullPackQualified": False,
        "heldMapQualified": False, "humanVisualAcceptance": False, "physicalInput": False}
    write(evidence / "collection.json", result, exclusive=True)
    print(json.dumps({"status": "passed", "scenario": plan["scenario"], "assertions": result["assertions"],
                      "collection": str(evidence / "collection.json")}))


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    prep = commands.add_parser("prepare")
    prep.add_argument("run_id")
    prep.add_argument("--scenario", choices=("client", "server"), required=True)
    for name in ("runtime", "candidate", "probe", "world-probe", "adapter", "cubature"):
        prep.add_argument("--" + name, type=Path, required=True)
    prep.add_argument("--java-home", type=Path)
    prep.add_argument("--eula-authorization")
    prep.add_argument("--timeout", type=int, default=600)
    prep.set_defaults(action=prepare)
    for name, action in (("launch", launch), ("collect", collect)):
        command = commands.add_parser(name)
        command.add_argument("run_id")
        command.set_defaults(action=action)
    args = parser.parse_args()
    if args.command == "prepare":
        if not 60 <= args.timeout <= 1200:
            parser.error("Launch deadline must be between 60 and 1200 seconds")
        if args.scenario != "server" and args.eula_authorization:
            parser.error("EULA authorization applies to the dedicated-server scenario")
    try:
        args.action(args)
    except (OSError, ValueError, KeyError, TypeError, RuntimeError, subprocess.SubprocessError, zipfile.BadZipFile) as error:
        parser.exit(1, f"Installed world qualification rejected: {error}\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
