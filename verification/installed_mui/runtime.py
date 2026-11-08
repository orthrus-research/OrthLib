"""Qualify the optional MUI adapter in fresh installed SRG client runs."""
from __future__ import annotations

import argparse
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
sys.path.insert(0, str(ROOT / "verification/native"))
from evidence_inputs import source_inputs, source_digest
from platform_target import load_target, target_identity, verify_jdk, validate_classfile, validate_receipt_platform, validate_client_graphics
from installed import runtime as platform_runtime
from collect import BASE_CHECKS, MUI_CHECKS, MUI_SHOTS, screenshot_shape

RUNS = ROOT / "run/installed-mui"
MUI_SHA256 = "4c16829c70b322aab735e73f53608fcabbf1d14956d5365c0c2b911c4d4dca54"
MUI_VERSION = "3.1.6"
BOOTSTRAP = "official-cleanroom-foundation-client"
describe = platform_runtime.describe
read = platform_runtime.read
write = platform_runtime.write
digest = platform_runtime.digest
verify_record = platform_runtime.verify_record
source_path = platform_runtime.source_path


def run_path(run_id: str) -> Path:
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]{0,79}", run_id):
        raise ValueError("Run identifier must be a simple fresh name")
    path = (RUNS / run_id).resolve()
    if path.parent != RUNS.resolve():
        raise ValueError("Run escapes the project-owned installed MUI root")
    return path


def inspect_artifact(path: Path, role: str, target: dict, version: str) -> dict:
    path = path.resolve(strict=True)
    platform_runtime.reject_signal_source(path)
    if path.suffix != ".jar" or any(part in path.stem.lower() for part in ("-mcp", "userdev")):
        raise ValueError("Installed candidates must be actual SRG JARs")
    if role == "modularui":
        if digest(path) != MUI_SHA256:
            raise ValueError("MUI must be the exact official CleanroomMC 3.1.6 runtime archive")
        return {"role": role, "version": MUI_VERSION, **describe(path)}
    if role == "orthlib":
        platform_runtime.inspect_candidate(path, role, target)
    with zipfile.ZipFile(path) as archive:
        names = archive.namelist()
        if len(names) != len(set(names)):
            raise ValueError("Candidate contains duplicate ZIP entries")
        classes = {name: archive.read(name) for name in names if name.endswith(".class")}
        if not classes:
            raise ValueError("Candidate contains no classes")
        for content in classes.values():
            validate_classfile(content, target)
        if role == "probe":
            if not path.stem.endswith("-native-probe-srg"):
                raise ValueError("Select the reobfuscated native-probe-srg artifact")
            if "dev/orthlib/verification/NativeProbeMod.class" not in classes:
                raise ValueError("Presentation probe entrypoint is absent")
            if any(not name.startswith("dev/orthlib/verification/") for name in classes):
                raise ValueError("Unrelated classes were embedded in the presentation probe")
            counterpart = path.with_name(path.stem.removesuffix("-srg") + ".jar")
        else:
            attributes = dict(line.split(": ", 1) for line in
                              archive.read("META-INF/MANIFEST.MF").decode("utf-8").replace("\r\n ", "").splitlines()
                              if ": " in line)
            if (attributes.get("Implementation-Version") != version or attributes.get("OrthLib-Platform") != target["id"]
                    or attributes.get("OrthLib-Java-Version") != "26" or attributes.get("ModType") != "CRL"):
                raise ValueError("OrthLib candidate manifest differs from the current exact build")
            if role == "adapter" and ("dev/orthlib/integration/mui/MuiPresentation.class" not in classes
                    or any(not name.startswith("dev/orthlib/integration/mui/") for name in classes)):
                raise ValueError("Adapter must contain only its optional integration classes")
            counterpart = path.with_name(path.stem + "-mcp.jar")
        if counterpart.exists() and digest(path) == digest(counterpart):
            raise ValueError("Installed candidate is identical to its MCP counterpart")
    return {"role": role, "classfileMajor": 70, "classfileMinor": 0, **describe(path)}


def prepare(args: argparse.Namespace) -> None:
    target = load_target(ROOT)
    run = run_path(args.run_id)
    if run.exists():
        raise ValueError("Run already exists; choose a fresh name")
    if args.scenario == "mui" and (args.adapter is None or args.modularui is None):
        raise ValueError("MUI presence requires the adapter and exact external MUI runtime JAR")
    if args.scenario == "base" and (args.adapter is not None or args.modularui is not None):
        raise ValueError("The absence scenario cannot include optional artifacts")
    runtime_path = args.runtime.resolve(strict=True)
    runtime = read(runtime_path)
    identity = target_identity(ROOT, target)
    if (runtime.get("schema") != 1 or runtime.get("userdev") is not False or runtime.get("target") != identity
            or runtime.get("mainClass") != platform_runtime.MAIN_CLASS):
        raise ValueError("Runtime must be the admitted exact installed platform cache")
    if any("modularui" in row.get("coordinate", "").lower() for row in runtime["libraries"]):
        raise ValueError("Optional MUI cannot already be hidden in the shared loader classpath")
    runtime_inputs = platform_runtime.immutable_runtime_inputs(runtime, "client")
    for row in runtime_inputs:
        verify_record(row)
    jdk = verify_jdk(args.java_home or Path(target["java"]["defaultHome"]), target)
    version = next(line.split("=", 1)[1] for line in (ROOT / "gradle.properties").read_text().splitlines()
                   if line.startswith("mod_version="))
    candidates = [inspect_artifact(args.candidate, "orthlib", target, version),
                  inspect_artifact(args.probe, "probe", target, version)]
    if args.scenario == "mui":
        candidates += [inspect_artifact(args.adapter, "adapter", target, version),
                       inspect_artifact(args.modularui, "modularui", target, version)]
    if len({Path(row["path"]).name for row in candidates}) != len(candidates):
        raise ValueError("Candidate filenames collide in the installed mod directory")
    game, evidence = run / "client", run / "evidence"
    (game / "mods").mkdir(parents=True)
    (game / "config").mkdir()
    evidence.mkdir()
    (run / "tmp").mkdir()
    (run / "home").mkdir()
    installed = []
    for row in candidates:
        copied = platform_runtime.copy_verified(Path(row["path"]), game / "mods" / Path(row["path"]).name,
                                                 row["sha256"], row["bytes"])
        installed.append({"role": row["role"], **copied})
    early = game / "config/forge_early.cfg"
    early.write_text("# OrthLib isolated adapter fixture\ngeneral {\n    B:DISABLE_PATCH_MOD_CHECK=true\n}\n", encoding="utf-8")
    options = game / "options.txt"
    options.write_text("fullscreen:false\nenableVsync:false\nrenderDistance:2\nmaxFps:60\nfboEnable:true\nguiScale:2\n", encoding="utf-8")
    configuration = [describe(early), describe(options)]
    sources = source_inputs(ROOT)
    with zipfile.ZipFile(evidence / "source-snapshot.zip", "x", zipfile.ZIP_DEFLATED) as archive:
        for relative, expected in sources.items():
            content = (ROOT / relative).read_bytes()
            if hashlib.sha256(content).hexdigest() != expected:
                raise ValueError("Source changed while preserving the candidate")
            archive.writestr(relative, content)
    fingerprint = source_digest({"source": sources, "target": identity, "scenario": args.scenario,
                                 "installed": installed, "runtime": describe(runtime_path), "configuration": configuration})
    props = {"enabled": "true", "runId": args.run_id, "scenario": args.scenario, "output": str(evidence),
             "exit": "true", "targetId": target["id"], "targetSha256": identity["sha256"], "inputFingerprint": fingerprint}
    vm = ["-Xms256M", "-Xmx2G", "-Dfile.encoding=UTF-8", "-Duser.language=en", "-Duser.country=US",
          "--enable-native-access=ALL-UNNAMED", "--add-opens=java.base/java.lang=ALL-UNNAMED",
          "--add-opens=java.base/java.lang.reflect=ALL-UNNAMED", "--add-opens=java.base/jdk.internal.loader=ALL-UNNAMED",
          "--add-opens=java.base/jdk.internal.reflect=ALL-UNNAMED", "-Djava.library.path=" + runtime["nativeDirectory"],
          "-Djava.io.tmpdir=" + str(run / "tmp"), "-Duser.home=" + str(run / "home"),
          "-Xlog:class+load=info:file=class-load.log:time,level,tags:filecount=0",
          "-Xlog:library=debug:file=native-libraries.log:time,level,tags:filecount=0",
          "--illegal-final-field-mutation=debug"]
    vm += ["-Dorthlib.verify." + key + "=" + value for key, value in props.items()]
    vm += ["-cp", os.pathsep.join(row["path"] for row in runtime["libraries"]), platform_runtime.MAIN_CLASS,
           "--gameDir", str(game), "--version", "OrthLib-A1-" + target["cleanroom"]["version"], "--tweakClass",
           "net.minecraftforge.fml.common.launcher.FMLTweaker", "--username", "OrthLibProbe",
           "--uuid", "00000000000040008000000000000026", "--accessToken", "0", "--userType", "legacy",
           "--assetsDir", runtime["assetsDirectory"], "--assetIndex", runtime["assetIndex"],
           "--width", "1280", "--height", "720", "--versionType", "Cleanroom"]
    arguments = evidence / "java.args"
    arguments.write_text("\n".join(platform_runtime.quote_argument(value) for value in vm) + "\n", encoding="utf-8")
    plan = {"schema": 1, "profile": "A1-installed", "runId": args.run_id, "scenario": args.scenario,
            "state": "prepared", "createdAtUtc": platform_runtime.now(), "platform": identity, "target": target,
            "jdk": jdk, "version": version, "runtimeManifest": describe(runtime_path), "runtimeInputs": runtime_inputs,
            "sourceInputs": sources, "sourceArchive": describe(evidence / "source-snapshot.zip"),
            "inputFingerprint": fingerprint, "candidateArtifacts": candidates, "installedArtifacts": installed,
            "configuration": configuration, "classpath": [describe(Path(row["path"])) for row in runtime["libraries"]],
            "argumentFile": describe(arguments), "gameDirectory": str(game), "bootstrap": BOOTSTRAP,
            "mapping": "SRG", "userdev": False, "timeoutSeconds": args.timeout,
            "argv": [str(Path(jdk["home"]) / "bin/java.exe"), "@" + str(arguments)],
            "fullPackQualified": False, "humanVisualAcceptance": False, "physicalInput": False}
    write(run / "launch.json", plan, exclusive=True)
    print(json.dumps({"state": "prepared", "scenario": args.scenario, "run": str(run)}))


def verify_plan(run: Path, plan: dict, *, before_launch: bool) -> None:
    target = load_target(ROOT)
    if (plan.get("schema") != 1 or plan.get("profile") != "A1-installed" or plan.get("runId") != run.name
            or plan.get("scenario") not in ("mui", "base") or plan.get("mapping") != "SRG"
            or plan.get("userdev") is not False or plan.get("bootstrap") != BOOTSTRAP
            or plan.get("platform") != target_identity(ROOT, target) or plan.get("target") != target):
        raise ValueError("Installed MUI launch identity differs")
    if source_inputs(ROOT) != plan["sourceInputs"]:
        raise ValueError("Source changed since candidate preparation")
    if verify_jdk(Path(plan["jdk"]["home"]), target) != plan["jdk"]:
        raise ValueError("Pinned JDK changed after preparation")
    records = [plan["runtimeManifest"], plan["sourceArchive"], plan["argumentFile"], *plan["candidateArtifacts"],
               *plan["installedArtifacts"], *plan["runtimeInputs"], *plan["classpath"]]
    if before_launch:
        records += plan["configuration"]
    for row in records:
        verify_record(row)
    game = Path(plan["gameDirectory"]).resolve()
    if game != run / "client":
        raise ValueError("Game directory escapes the owned run")
    required_roles = {"orthlib", "probe"} | ({"adapter", "modularui"} if plan["scenario"] == "mui" else set())
    if ({row["role"] for row in plan["installedArtifacts"]} != required_roles
            or len(plan["installedArtifacts"]) != len(required_roles)):
        raise ValueError("Installed artifact role inventory differs from the scenario")
    if {str(path.resolve()) for path in (game / "mods").rglob("*.jar")} != {row["path"] for row in plan["installedArtifacts"]}:
        raise ValueError("Installed mod inventory changed")


def launch(args: argparse.Namespace) -> None:
    run = run_path(args.run_id)
    plan = read(run / "launch.json")
    if plan.get("state") != "prepared":
        raise ValueError("Only a fresh prepared run may launch")
    verify_plan(run, plan, before_launch=True)
    environment = os.environ.copy()
    for name in ("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS"):
        environment.pop(name, None)
    environment["JAVA_HOME"] = plan["jdk"]["home"]
    flags = subprocess.CREATE_NO_WINDOW | subprocess.CREATE_NEW_PROCESS_GROUP if os.name == "nt" else 0
    with (run / "process.log").open("xb") as log:
        process = subprocess.Popen(plan["argv"], cwd=plan["gameDirectory"], env=environment, stdout=log,
                                   stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL, creationflags=flags)
        plan.update(state="started", startedAtUtc=platform_runtime.now(), launcherPid=process.pid)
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
            plan.update(state="timed_out", endedAtUtc=platform_runtime.now())
            write(run / "launch.json", plan)
            raise RuntimeError("Installed adapter run timed out; evidence retained")
    plan.update(state="exited", launcherExitCode=code, endedAtUtc=platform_runtime.now())
    write(run / "launch.json", plan)
    if code != 0:
        raise RuntimeError(f"Installed client exited unsuccessfully: {code}")
    print(json.dumps({"state": "exited", "code": code, "run": str(run)}))


def validate_receipt(plan: dict, receipt: dict, target: dict) -> None:
    if (receipt.get("schema") != 2 or receipt.get("runId") != plan["runId"] or receipt.get("scenario") != plan["scenario"]
            or receipt.get("platform") != plan["platform"] or receipt.get("inputFingerprint") != plan["inputFingerprint"]):
        raise ValueError("Presentation receipt identity differs from prepared inputs")
    if receipt.get("status") != "passed" or receipt.get("errors") != []:
        raise ValueError("Presentation probe reported failure")
    validate_receipt_platform(receipt, target)
    validate_client_graphics(receipt, target)
    observed = receipt.get("observed", {})
    if (observed.get("pid") != plan["launcherPid"] or observed.get("deobfuscatedEnvironment") is not False
            or source_path(observed.get("workingDirectory")) != Path(plan["gameDirectory"]).resolve()):
        raise ValueError("Receipt is not from the actual installed process/directory/mapping")
    if receipt.get("modularuiLoaded") != (plan["scenario"] == "mui"):
        raise ValueError("MUI presence differs from selected scenario")
    if any(receipt.get(key) is not False for key in ("humanVisualAcceptance", "physicalInput", "fullPackQualified")):
        raise ValueError("Receipt overstates its qualification boundary")
    mods = {"orthlib": "orthlib", "probe": "orthlib_native_probe", "modularui": "modularui"}
    for row in plan["installedArtifacts"]:
        role = row["role"]
        if source_path(observed.get("codeSources", {}).get(role)) != Path(row["path"]).resolve():
            raise ValueError(f"Actual {role} class source differs from installed candidate")
        if role in mods and source_path(observed.get("modSources", {}).get(mods[role])) != Path(row["path"]).resolve():
            raise ValueError(f"Actual {role} mod source differs from installed candidate")
    if plan["scenario"] == "base" and any(key in observed.get("codeSources", {}) for key in ("adapter", "modularui")):
        raise ValueError("Optional class source appeared in absence scenario")
    expected = MUI_CHECKS if plan["scenario"] == "mui" else BASE_CHECKS
    checks = receipt.get("checks")
    if (not isinstance(checks, dict) or set(checks) != expected
            or any(not isinstance(row, dict) or row.get("passed") is not True for row in checks.values())):
        raise ValueError("Presentation assertion inventory is incomplete or failed")
    shots = {"screenshots/" + name for name in (MUI_SHOTS if plan["scenario"] == "mui" else {"01-base-menu.png"})}
    if not isinstance(receipt.get("screenshots"), list) or set(receipt["screenshots"]) != shots or len(receipt["screenshots"]) != len(shots):
        raise ValueError("Presentation screenshot inventory differs from selected scenario")


def inspect_class_sources(path: Path, plan: dict, receipt: dict) -> dict:
    content = path.read_text(encoding="utf-8", errors="replace")
    loaded = {}
    for name, source in re.findall(r"\[class,load\]\s+(\S+)\s+source:\s+([^\r\n]+)", content):
        loaded.setdefault(name, set()).add(source)
    required = {"dev.orthlib.OrthLib": "orthlib", "dev.orthlib.verification.NativeProbeMod": "probe",
                "net.minecraft.client.Minecraft": "minecraftClient", "net.minecraftforge.fml.common.Loader": "cleanroom",
                "org.lwjgl.Version": "lwjgl"}
    if plan["scenario"] == "mui":
        required.update({"dev.orthlib.integration.mui.MuiPresentation": "adapter",
                         "com.cleanroommc.modularui.api.IThemeApi": "modularui"})
    else:
        forbidden = sorted(name for name in loaded if name.startswith(("com.cleanroommc.modularui.", "dev.orthlib.integration.mui."))
                           or name == "dev.orthlib.verification.MuiClientProbe")
        if forbidden:
            raise ValueError("Absence run loaded optional classes: " + ", ".join(forbidden[:8]))
    observed = receipt["observed"]["codeSources"]
    actual = {}
    for name, key in required.items():
        sources = loaded.get(name, set())
        expected = source_path(observed[key])
        if not sources or {source_path(source) for source in sources} != {expected}:
            raise ValueError(f"Class-load log does not establish the reported {key} origin")
        actual[key] = describe(expected)
    admitted = {Path(row["path"]).resolve() for row in plan["classpath"]}
    for key in ("cleanroom", "minecraftClient", "lwjgl"):
        if Path(actual[key]["path"]) not in admitted:
            raise ValueError(f"Actual {key} is outside admitted installed runtime inputs")
    return {"log": describe(path), "loadedClassCount": len(loaded), "actualSources": actual,
            "optionalClassesAbsent": plan["scenario"] == "base"}


def collect(args: argparse.Namespace) -> None:
    run = run_path(args.run_id)
    plan = read(run / "launch.json")
    if plan.get("state") != "exited" or plan.get("launcherExitCode") != 0:
        raise ValueError("Actual installed process did not exit successfully")
    verify_plan(run, plan, before_launch=False)
    evidence = run / "evidence"
    receipt = read(evidence / "receipt.json")
    validate_receipt(plan, receipt, load_target(ROOT))
    class_sources = inspect_class_sources(run / "client/class-load.log", plan, receipt)
    natives = platform_runtime.inspect_native_loads(run / "client/native-libraries.log", plan | {"scenario": "client"})
    process_log = platform_runtime.inspect_runtime_log(run / "process.log")
    screenshots = []
    for relative in receipt["screenshots"]:
        path = evidence / platform_runtime.safe_relative(relative)
        width, height = screenshot_shape(path.read_bytes())
        screenshots.append({**describe(path), "width": width, "height": height})
    # Events independently show each passed check and all required captures.
    events = [json.loads(line) for line in (evidence / "events.jsonl").read_text(encoding="utf-8").splitlines()]
    checked = [row.get("name") for row in events if row.get("type") == "check" and row.get("passed") is True]
    expected_checks = set(receipt["checks"]) - {"no_world_or_connection"}
    if set(checked) != expected_checks or len(checked) != len(expected_checks) or any(row.get("type") == "failure" for row in events):
        raise ValueError("Event log does not confirm the complete successful check inventory")
    captured = [row.get("path") for row in events if row.get("type") == "screenshot"]
    if sorted(captured) != sorted(receipt["screenshots"]):
        raise ValueError("Event log screenshot inventory differs from receipt")
    result = {"schema": 1, "profile": "A1-installed", "status": "passed", "runId": run.name, "scenario": plan["scenario"],
              "collectedAtUtc": platform_runtime.now(), "platform": plan["platform"], "inputFingerprint": plan["inputFingerprint"],
              "launch": describe(run / "launch.json"), "receipt": describe(evidence / "receipt.json"),
              "events": describe(evidence / "events.jsonl"), "log": process_log, "sourceArchive": plan["sourceArchive"],
              "candidateArtifacts": plan["candidateArtifacts"], "installedArtifacts": plan["installedArtifacts"],
              "runtimeManifest": plan["runtimeManifest"], "classLoads": class_sources, "nativeLoads": natives,
              "assertions": len(receipt["checks"]), "screenshots": screenshots,
              "testedArtifactMapping": "Installed SRG artifacts via official Cleanroom Foundation bootstrap",
              "installableArtifactRuntimeQualified": True, "fullPackQualified": False,
              "humanVisualAcceptance": False, "physicalInput": False}
    write(evidence / "collection.json", result, exclusive=True)
    print(json.dumps({"status": "passed", "scenario": plan["scenario"], "assertions": result["assertions"],
                      "collection": str(evidence / "collection.json")}))


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    prep = commands.add_parser("prepare")
    prep.add_argument("run_id")
    prep.add_argument("--scenario", choices=("base", "mui"), required=True)
    prep.add_argument("--runtime", type=Path, required=True)
    prep.add_argument("--candidate", type=Path, required=True)
    prep.add_argument("--probe", type=Path, required=True)
    prep.add_argument("--adapter", type=Path)
    prep.add_argument("--modularui", type=Path)
    prep.add_argument("--java-home", type=Path)
    prep.add_argument("--timeout", type=int, default=600)
    prep.set_defaults(action=prepare)
    for name, action in (("launch", launch), ("collect", collect)):
        command = commands.add_parser(name)
        command.add_argument("run_id")
        command.set_defaults(action=action)
    args = parser.parse_args()
    if args.command == "prepare" and not 60 <= args.timeout <= 1200:
        parser.error("Launch deadline must be between 60 and 1200 seconds")
    try:
        args.action(args)
    except (OSError, ValueError, KeyError, TypeError, RuntimeError, subprocess.SubprocessError, zipfile.BadZipFile) as error:
        parser.exit(1, f"Installed MUI qualification rejected: {error}\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
