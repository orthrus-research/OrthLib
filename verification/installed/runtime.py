"""Prepare and qualify actual installed Cleanroom/SRG runs in OrthLib-owned directories.

The reusable cache contains only verified loader libraries, natives and official
Minecraft assets. No donor mods, configuration, accounts or worlds are imported.
"""
from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
import hashlib
from http.client import IncompleteRead
import json
import os
from pathlib import Path, PurePosixPath
import re
import shutil
import subprocess
import sys
import time
from urllib.error import HTTPError, URLError
import urllib.request
from urllib.parse import unquote, urlparse
import uuid
import zipfile

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "verification"))
from evidence_inputs import source_inputs, source_digest
from platform_target import load_target, target_identity, verify_jdk, validate_classfile, validate_receipt_platform, validate_client_graphics

RUNS = ROOT / "run/installed"
CACHES = ROOT / ".local/installed-runtime"
MAIN_CLASS = "top.outlands.foundation.boot.Foundation"
COMMON_CHECKS = {"orthlib_loaded", "cleanroom_version", "java_major", "java_runtime", "java_vendor",
                 "target_identity", "mapping_environment", "mui_absent", "adapter_absent",
                 "core_contract_usable", "resource_scope_cleanup"}
CLIENT_CHECKS = {"main_menu_only", "client_thread", "lwjgl_version", "gl_context_current", "root_png_valid",
                 "root_png_dimension_rejection", "root_image_cache_invalidation"}
SERVER_CHECKS = {"dedicated_server", "server_started", "server_thread", "world_available"}


def now() -> str:
    return datetime.now(timezone.utc).isoformat()


def read(path: Path) -> dict:
    return json.loads(path.read_text(encoding="utf-8"))


def write(path: Path, value: dict, *, exclusive: bool = False) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("x" if exclusive else "w", encoding="utf-8") as stream:
        stream.write(json.dumps(value, indent=2) + "\n")


def digest(path: Path, algorithm: str = "sha256") -> str:
    result = hashlib.new(algorithm)
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1 << 20), b""):
            result.update(chunk)
    return result.hexdigest()


def describe(path: Path) -> dict:
    path = path.resolve(strict=True)
    if not path.is_file():
        raise ValueError(f"Not a regular input file: {path}")
    return {"path": str(path), "bytes": path.stat().st_size, "sha256": digest(path)}


def verify_record(record: dict) -> Path:
    path = Path(record["path"])
    actual = describe(path)
    if actual != {key: record.get(key) for key in actual}:
        raise ValueError(f"Input changed: {path}")
    return path


def safe_relative(value: str) -> Path:
    if not isinstance(value, str) or "\\" in value or ":" in value:
        raise ValueError("Runtime relative path is invalid")
    path = PurePosixPath(value)
    if path.is_absolute() or not path.parts or any(part in ("", ".", "..") for part in value.split("/")):
        raise ValueError("Runtime relative path escapes its root")
    return Path(*path.parts)


def reject_signal_source(path: Path) -> None:
    # The historical reference manifest has a Signal asset pointer. Never follow it.
    if path.resolve().as_posix().casefold().startswith("e:/menumod/"):
        raise ValueError("Original Signal paths are not permitted as installed-runtime inputs")


def copy_verified(source: Path, destination: Path, expected_sha256: str, expected_size: int | None = None) -> dict:
    reject_signal_source(source)
    if digest(source) != expected_sha256 or (expected_size is not None and source.stat().st_size != expected_size):
        raise ValueError(f"Reference input differs from recorded identity: {source}")
    destination.parent.mkdir(parents=True, exist_ok=True)
    if destination.exists():
        if digest(destination) != expected_sha256:
            raise ValueError(f"Existing cache bytes differ: {destination}")
    else:
        shutil.copyfile(source, destination)
    result = describe(destination)
    if result["sha256"] != expected_sha256:
        raise ValueError(f"Copy verification failed: {destination}")
    return result


def download(url: str, destination: Path, sha1: str, size: int) -> dict:
    if urlparse(url).scheme != "https" or not re.fullmatch(r"[0-9a-f]{40}", sha1) or size <= 0:
        raise ValueError("Download requires HTTPS, an official SHA-1 and positive exact size")
    destination.parent.mkdir(parents=True, exist_ok=True)
    if not destination.exists():
        for attempt in range(3):
            # Failed transfers remain evidence and cannot prevent a fresh retry.
            temporary = destination.with_suffix(destination.suffix + "." + uuid.uuid4().hex + ".download")
            request = urllib.request.Request(url, headers={"User-Agent": "OrthLib-installed-qualification"})
            try:
                with urllib.request.urlopen(request, timeout=45) as response, temporary.open("xb") as stream:
                    total = 0
                    for chunk in iter(lambda: response.read(1 << 20), b""):
                        total += len(chunk)
                        if total > size:
                            raise ValueError("Downloaded input exceeds its declared size")
                        stream.write(chunk)
                break
            except HTTPError as error:
                if error.code not in (429, 500, 502, 503, 504) or attempt == 2:
                    raise
            except (URLError, TimeoutError, ConnectionError, IncompleteRead):
                if attempt == 2:
                    raise
            time.sleep(0.5 * (attempt + 1))
        if temporary.stat().st_size != size or digest(temporary, "sha1") != sha1:
            raise ValueError(f"Downloaded input failed official identity check: {url}")
        temporary.replace(destination)
    if destination.stat().st_size != size or digest(destination, "sha1") != sha1:
        raise ValueError(f"Cached downloaded input drift: {destination}")
    return {**describe(destination), "url": url, "officialSha1": sha1}


def official_artifacts(metadata: dict) -> dict[str, dict]:
    artifacts = {}
    for entry in metadata["libraries"]:
        downloads = entry.get("downloads", {})
        values = ([(None, downloads["artifact"])] if "artifact" in downloads else []) + list(downloads.get("classifiers", {}).items())
        for classifier, value in values:
            coordinate = entry["name"].split(":")
            group, artifact, version = coordinate[:3]
            classifier = classifier or (coordinate[3] if len(coordinate) > 3 else None)
            filename = artifact + "-" + version + ("-" + classifier if classifier else "") + ".jar"
            relative = value.get("path", group.replace(".", "/") + "/" + artifact + "/" + version + "/" + filename)
            safe_relative(relative)
            previous = artifacts.get(relative)
            if previous is not None and (previous.get("sha1"), previous.get("size")) != (value.get("sha1"), value.get("size")):
                raise ValueError("Official metadata declares conflicting identities for " + relative)
            artifacts[relative] = value
    artifacts["com/mojang/minecraft/1.12.2/minecraft-1.12.2-client.jar"] = metadata["downloads"]["client"]
    return artifacts


def cache_prepare(args: argparse.Namespace) -> None:
    target = load_target(ROOT)
    reference_path = args.reference_manifest.resolve(strict=True)
    reject_signal_source(reference_path)
    reference = read(reference_path)
    if (reference.get("loader") != target["cleanroom"]["version"] or reference.get("userdev") is not False
            or reference.get("mainClass") != MAIN_CLASS or reference.get("platform") != {"os": "windows", "arch": "x64"}):
        raise ValueError("Reference must identify the exact installed Windows x64 Cleanroom target")
    metadata_path = Path(reference["sourceManifest"]["path"])
    reject_signal_source(metadata_path)
    verify_record(reference["sourceManifest"])
    metadata = read(metadata_path)
    if metadata.get("id") != "Cleanroom-" + target["cleanroom"]["version"] or metadata.get("mainClass") != MAIN_CLASS:
        raise ValueError("Official installer metadata differs from selected loader")
    cache = CACHES / target["id"]
    cache.mkdir(parents=True, exist_ok=True)
    if (cache / "runtime.json").exists():
        raise ValueError("A completed runtime cache already exists; reuse it without rewriting its receipt")
    official = official_artifacts(metadata)
    libraries = []
    for entry in reference["libraries"]:
        relative = entry["path"]
        declared = official.get(relative)
        if declared is None or declared.get("sha1") != entry.get("sha1") or declared.get("size") != entry.get("bytes"):
            raise ValueError(f"Reference library is not the exact official metadata artifact: {relative}")
        source = Path(entry["absolutePath"])
        record = copy_verified(source, cache / "libraries" / safe_relative(relative), entry["sha256"], entry["bytes"])
        if digest(Path(record["path"]), "sha1") != declared["sha1"]:
            raise ValueError(f"Official library SHA-1 differs: {relative}")
        libraries.append({**record, "relativePath": relative, "coordinate": entry["coordinate"],
                          "officialSha1": declared["sha1"], "source": str(source)})
    native_records = []
    copied_libraries = {str(Path(entry["source"]).resolve()): entry for entry in libraries}
    for entry in reference["nativeInputs"]:
        source = Path(entry["path"])
        jar = copied_libraries.get(str(Path(entry["sourceJar"]).resolve()))
        if jar is None:
            raise ValueError("Native extraction source is not an admitted official library")
        with zipfile.ZipFile(jar["path"]) as archive:
            content = archive.read(entry["sourceEntry"])
        if len(content) != entry["bytes"] or hashlib.sha256(content).hexdigest() != entry["sha256"]:
            raise ValueError("Native bytes do not match their official library entry")
        record = copy_verified(source, cache / "natives" / source.name, entry["sha256"], entry["bytes"])
        native_records.append({**record, "source": str(source), "sourceJar": jar["path"], "sourceEntry": entry["sourceEntry"]})
    server_meta = metadata["downloads"]["server"]
    server = download(server_meta["url"], cache / "minecraft-server-1.12.2.jar", server_meta["sha1"], server_meta["size"])
    index_meta = metadata["assetIndex"]
    index = download(index_meta["url"], cache / "assets/indexes" / (index_meta["id"] + ".json"),
                     index_meta["sha1"], index_meta["size"])
    objects = read(Path(index["path"]))["objects"]
    # Unique content hashes prevent concurrent writes for logical aliases.
    unique = {value["hash"]: value["size"] for value in objects.values()}
    def asset(item: tuple[str, int]) -> dict:
        content_hash, size = item
        relative = content_hash[:2] + "/" + content_hash
        return download("https://resources.download.minecraft.net/" + relative,
                        cache / "assets/objects" / relative, content_hash, size)
    with ThreadPoolExecutor(max_workers=8) as executor:
        assets = list(executor.map(asset, sorted(unique.items())))
    metadata_copy = copy_verified(metadata_path, cache / "official-version.json", digest(metadata_path))
    reference_copy = copy_verified(reference_path, cache / "reference-runtime.json", digest(reference_path))
    record = {"schema": 1, "target": target_identity(ROOT, target), "createdAtUtc": now(), "userdev": False,
              "mainClass": MAIN_CLASS, "loader": target["cleanroom"]["version"], "libraries": libraries,
              "nativeInputs": native_records, "nativeDirectory": str(cache / "natives"),
              "serverVanilla": server, "assetsDirectory": str(cache / "assets"), "assetIndex": index_meta["id"],
              "assetIndexInput": index, "assetObjects": assets, "officialMetadata": metadata_copy,
              "referenceManifest": reference_copy,
              "scope": "Copy-only loader artifacts and official downloaded Minecraft inputs; original Signal asset pointer ignored; no mods, worlds or user configuration imported."}
    write(cache / "runtime.json", record, exclusive=True)
    print(json.dumps({"runtime": str(cache / "runtime.json"), "libraries": len(libraries), "assets": len(assets)}))


def run_path(run_id: str) -> Path:
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]{0,79}", run_id):
        raise ValueError("Run identifier must be a simple fresh name")
    result = (RUNS / run_id).resolve()
    if result.parent != RUNS.resolve():
        raise ValueError("Run escapes the project-owned installed root")
    return result


def inspect_candidate(path: Path, role: str, target: dict) -> dict:
    if not path.is_file() or not path.name.endswith(".jar") or "-mcp" in path.stem or "userdev" in path.name:
        raise ValueError("Select an actual installable SRG candidate, not a development artifact")
    with zipfile.ZipFile(path) as archive:
        classes = {name: archive.read(name) for name in archive.namelist() if name.endswith(".class")}
        if not classes:
            raise ValueError("Candidate contains no classfiles")
        for code in classes.values():
            validate_classfile(code, target)
        if role == "orthlib":
            if "dev/orthlib/OrthLib.class" not in classes or any(name.startswith("dev/orthlib/verification/") for name in classes):
                raise ValueError("Root candidate identity or production isolation failed")
            if any(b"com/cleanroommc/modularui/" in code for code in classes.values()):
                raise ValueError("Optional MUI leaked into root candidate")
        elif not any(name.startswith("dev/orthlib/verification/") for name in classes):
            raise ValueError("Platform probe does not contain its verification namespace")
    counterpart = path.with_name(path.stem + "-mcp.jar")
    if counterpart.exists() and digest(counterpart) == digest(path):
        raise ValueError("Installed candidate is identical to its MCP counterpart; remapping not established")
    return {"role": role, **describe(path), "classfileMajor": 70, "classfileMinor": 0}


def immutable_runtime_inputs(runtime: dict, scenario: str) -> list[dict]:
    inputs = list(runtime["libraries"]) + list(runtime["nativeInputs"]) + [runtime["officialMetadata"], runtime["referenceManifest"]]
    if scenario == "server":
        inputs += [runtime["serverVanilla"]]
    else:
        inputs += [runtime["assetIndexInput"], *runtime["assetObjects"]]
    return inputs


def quote_argument(value: str) -> str:
    if any(character in value for character in ("\n", "\r", "\0")):
        raise ValueError("Java arguments cannot contain line breaks or NUL")
    return '"' + value.replace("\\", "\\\\").replace('"', '\\"') + '"'


def capability_profile(name: str) -> dict:
    if name == "platform":
        return {"schema": 1, "name": name, "extensions": [], "checks": [],
                "screenshots": ["screenshots/main-menu.png"], "artifactClassifier": "platform-probe"}
    if name not in ("program", "rendering"):
        raise ValueError("Unknown installed capability profile")
    profile = read(ROOT / "verification/capabilities" / (name + ".json"))
    if profile.get("schema") != 1 or profile.get("name") != name or profile.get("enabled") is not True:
        raise ValueError("Capability profile is not ready for qualification")
    checks, captures = profile.get("checks"), profile.get("screenshots")
    if (profile.get("extensions") != [name] or not isinstance(checks, list) or not 1 <= len(checks) <= 100
            or len(set(checks)) != len(checks) or any(not re.fullmatch(name + r"_[a-z0-9_]+", check) for check in checks)
            or not isinstance(captures, list) or not 1 <= len(captures) <= 16 or len(set(captures)) != len(captures)
            or "screenshots/main-menu.png" not in captures
            or any(not re.fullmatch(r"screenshots/[A-Za-z0-9._-]+\.png", capture) for capture in captures)):
        raise ValueError("Incomplete or malformed capability acceptance profile")
    return profile


def prepare(args: argparse.Namespace) -> None:
    target = load_target(ROOT)
    profile = capability_profile(getattr(args, "profile", "platform"))
    if args.scenario == "server" and profile["name"] != "platform":
        raise ValueError("Client capability cannot run on the dedicated server")
    if not args.probe.name.endswith("-" + profile["artifactClassifier"] + ".jar"):
        raise ValueError("Selected probe artifact does not implement this profile")
    run = run_path(args.run_id)
    if run.exists():
        raise ValueError("Run already exists; choose a new identifier")
    runtime_path = args.runtime.resolve(strict=True)
    runtime = read(runtime_path)
    if runtime.get("schema") != 1 or runtime.get("userdev") is not False or runtime.get("target") != target_identity(ROOT, target):
        raise ValueError("Installed runtime cache target does not match the current exact target")
    if runtime.get("mainClass") != MAIN_CLASS:
        raise ValueError("Unknown installed bootstrap route")
    for record in immutable_runtime_inputs(runtime, args.scenario):
        verify_record(record)
    jdk = verify_jdk(args.java_home or Path(target["java"]["defaultHome"]), target)
    candidates = [inspect_candidate(args.candidate.resolve(), "orthlib", target),
                  inspect_candidate(args.probe.resolve(), "probe", target)]
    game, evidence = run / args.scenario, run / "evidence"
    (game / "mods").mkdir(parents=True)
    evidence.mkdir()
    (run / "tmp").mkdir()
    (run / "home").mkdir()
    installed = []
    for record in candidates:
        installed.append({"role": record["role"], **copy_verified(Path(record["path"]), game / "mods" / Path(record["path"]).name,
                                                                  record["sha256"], record["bytes"])})
    # Public loader setting verified against the exact 0.7.14-alpha universal
    # bytecode and tagged source. This fixture contains only OrthLib and its probe;
    # a patch-mod advisory must not add unrelated mod dependencies to the test.
    early = game / "config/forge_early.cfg"
    early.parent.mkdir()
    early.write_text("# OrthLib isolated root/probe fixture only\ngeneral {\n    B:DISABLE_PATCH_MOD_CHECK=true\n}\n", encoding="utf-8")
    configuration = [describe(early)]
    if args.scenario == "server":
        properties = game / "server.properties"
        properties.write_text("server-ip=127.0.0.1\nserver-port=0\nonline-mode=false\nmax-players=1\nlevel-name=world\nlevel-seed=472026\nlevel-type=FLAT\ngenerator-settings=3;minecraft:bedrock,2*minecraft:dirt,minecraft:grass;1;\nspawn-protection=0\nview-distance=2\nallow-nether=false\ngenerate-structures=false\nenable-rcon=false\nenable-query=false\n", encoding="utf-8")
        eula = game / "eula.txt"
        eula.write_text("# Fresh OrthLib isolated dedicated-server qualification\neula=" + ("true" if args.eula_authorization else "false") + "\n", encoding="utf-8")
        configuration += [describe(properties), describe(eula)]
        if args.eula_authorization:
            write(evidence / "eula-authorization.json", {"scope": "This fresh OrthLib test run only", "runId": args.run_id,
                  "authorization": args.eula_authorization, "recordedAtUtc": now()}, exclusive=True)
            configuration.append(describe(evidence / "eula-authorization.json"))
    else:
        options = game / "options.txt"
        options.write_text("fullscreen:false\nenableVsync:false\nrenderDistance:2\nmaxFps:60\nfboEnable:true\n", encoding="utf-8")
        configuration.append(describe(options))
    sources = source_inputs(ROOT)
    with zipfile.ZipFile(evidence / "source-snapshot.zip", "x", zipfile.ZIP_DEFLATED) as archive:
        for relative, expected in sources.items():
            content = (ROOT / relative).read_bytes()
            if hashlib.sha256(content).hexdigest() != expected:
                raise ValueError("Source changed while preserving installed launch snapshot")
            archive.writestr(relative, content)
    libraries = list(runtime["libraries"])
    if args.scenario == "server":
        libraries = [entry for entry in libraries if entry["coordinate"] != "com.mojang:minecraft:1.12.2:client"]
        libraries.append(runtime["serverVanilla"])
    fingerprint = source_digest({"source": sources, "target": target_identity(ROOT, target),
                                 "installed": installed, "runtime": describe(runtime_path), "configuration": configuration,
                                 "profile": profile})
    bootstrap = "official-cleanroom-foundation-" + args.scenario
    props = {"enabled": "true", "runId": args.run_id, "scenario": args.scenario, "targetId": target["id"],
             "targetSha256": target_identity(ROOT, target)["sha256"],
             "output": str(evidence), "runRoot": str(run), "inputFingerprint": fingerprint, "mapping": "SRG",
             "bootstrap": bootstrap, "expectedJavaMajor": "26", "expectedJavaRuntime": target["java"]["runtimeVersion"],
             "expectedJavaVendor": target["java"]["vendor"], "expectedCleanroom": target["cleanroom"]["version"],
             "expectedLwjgl": target["lwjgl"]["version"], "exit": "true", "extensions": ",".join(profile["extensions"])}
    vm = ["-Xms256M", "-Xmx2G", "-Dfile.encoding=UTF-8", "-Duser.language=en", "-Duser.country=US",
          "--enable-native-access=ALL-UNNAMED", "--add-opens=java.base/java.lang=ALL-UNNAMED",
          "--add-opens=java.base/java.lang.reflect=ALL-UNNAMED", "--add-opens=java.base/jdk.internal.loader=ALL-UNNAMED",
          "--add-opens=java.base/jdk.internal.reflect=ALL-UNNAMED", "-Djava.library.path=" + runtime["nativeDirectory"],
          "-Djava.io.tmpdir=" + str(run / "tmp"), "-Duser.home=" + str(run / "home"),
          "-Xlog:class+load=info:file=class-load.log:time,level,tags:filecount=0",
          "-Xlog:library=debug:file=native-libraries.log:time,level,tags:filecount=0",
          "--illegal-final-field-mutation=debug"]
    vm += ["-Dorthlib.platform." + key + "=" + value for key, value in props.items()]
    if args.scenario == "server":
        vm += ["-Dterminal.jline=false", "-Dterminal.ansi=false"]
    vm += ["-cp", os.pathsep.join(entry["path"] for entry in libraries), MAIN_CLASS, "--gameDir", str(game),
           "--version", "OrthLib-P0-" + target["cleanroom"]["version"], "--tweakClass",
           "net.minecraftforge.fml.common.launcher.FMLServerTweaker" if args.scenario == "server" else "net.minecraftforge.fml.common.launcher.FMLTweaker"]
    if args.scenario == "server":
        vm += ["nogui"]
    else:
        vm += ["--username", "OrthLibProbe", "--uuid", "00000000000040008000000000000026", "--accessToken", "0",
               "--userType", "legacy", "--assetsDir", runtime["assetsDirectory"], "--assetIndex", runtime["assetIndex"],
               "--width", "960", "--height", "540", "--versionType", "Cleanroom"]
    args_path = evidence / "java.args"
    args_path.write_text("\n".join(quote_argument(value) for value in vm) + "\n", encoding="utf-8")
    plan = {"schema": 1, "runId": args.run_id, "scenario": args.scenario, "state": "prepared", "createdAtUtc": now(),
            "profile": profile["name"], "capabilityProfile": profile,
            "target": target_identity(ROOT, target), "java": jdk, "runtimeManifest": describe(runtime_path),
            "sourceInputs": sources, "sourceArchive": describe(evidence / "source-snapshot.zip"),
            "inputFingerprint": fingerprint, "candidateArtifacts": candidates, "installedArtifacts": installed,
            "configuration": configuration, "runtimeInputs": immutable_runtime_inputs(runtime, args.scenario),
            "classpath": [describe(Path(entry["path"])) for entry in libraries], "argumentFile": describe(args_path),
            "gameDirectory": str(game), "bootstrap": bootstrap, "mapping": "SRG", "userdev": False,
            "patchModPresenceAdvisory": "Disabled through public forge_early.cfg for the root/probe-only fixture",
            "eulaAuthorized": bool(args.eula_authorization) if args.scenario == "server" else None,
            "argv": [str(Path(jdk["home"]) / "bin/java.exe"), "@" + str(args_path)],
            "timeoutSeconds": args.timeout, "fullPackQualified": False, "humanVisualAcceptance": False}
    write(run / "launch.json", plan, exclusive=True)
    print(json.dumps({"state": "prepared", "run": str(run), "eulaAuthorized": plan["eulaAuthorized"]}))


def verify_plan(run: Path, plan: dict, *, before_launch: bool) -> None:
    target = load_target(ROOT)
    if "capabilityProfile" in plan and plan["capabilityProfile"] != capability_profile(plan.get("profile", "platform")):
        raise ValueError("Capability acceptance profile changed after preparation")
    if plan.get("schema") != 1 or plan.get("runId") != run.name or plan.get("scenario") not in ("client", "server"):
        raise ValueError("Unknown installed plan identity")
    if plan.get("target") != target_identity(ROOT, target) or plan.get("mapping") != "SRG" or plan.get("userdev") is not False:
        raise ValueError("Installed platform/mapping identity mismatch")
    if source_inputs(ROOT) != plan["sourceInputs"]:
        raise ValueError("Current source differs from the exact prepared installed candidate")
    if verify_jdk(Path(plan["java"]["home"]), target) != plan["java"]:
        raise ValueError("Selected JDK changed after preparation")
    records = [plan["runtimeManifest"], plan["sourceArchive"], plan["argumentFile"], *plan["candidateArtifacts"],
               *plan["installedArtifacts"], *plan["runtimeInputs"], *plan["classpath"]]
    # Minecraft legitimately rewrites options/server.properties during execution.
    if before_launch:
        records += plan["configuration"]
    for record in records:
        verify_record(record)
    game = Path(plan["gameDirectory"]).resolve()
    if game != run / plan["scenario"]:
        raise ValueError("Installed game directory escapes its owned run")
    actual_mods = {str(path.resolve()) for path in (game / "mods").rglob("*.jar")}
    if actual_mods != {record["path"] for record in plan["installedArtifacts"]}:
        raise ValueError("Installed mod inventory differs from root-only candidate/probe")


def launch(args: argparse.Namespace) -> None:
    run = run_path(args.run_id)
    plan = read(run / "launch.json")
    if plan.get("state") != "prepared":
        raise ValueError("Only a fresh prepared installed run can be launched")
    verify_plan(run, plan, before_launch=True)
    if plan["scenario"] == "server" and plan.get("eulaAuthorized") is not True:
        raise ValueError("Server candidate is prepared; explicit Minecraft EULA authorization is still required")
    environment = os.environ.copy()
    for key in ("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS"):
        environment.pop(key, None)
    environment["JAVA_HOME"] = plan["java"]["home"]
    flags = subprocess.CREATE_NO_WINDOW | subprocess.CREATE_NEW_PROCESS_GROUP if os.name == "nt" else 0
    with (run / "process.log").open("xb") as output:
        process = subprocess.Popen(plan["argv"], cwd=plan["gameDirectory"], env=environment, stdout=output,
                                   stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL, creationflags=flags)
        plan.update(state="started", startedAtUtc=now(), launcherPid=process.pid)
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
            plan.update(state="timed_out", endedAtUtc=now())
            write(run / "launch.json", plan)
            raise RuntimeError("Installed run timed out; all evidence retained")
    plan.update(state="exited", launcherExitCode=code, endedAtUtc=now())
    write(run / "launch.json", plan)
    print(json.dumps({"state": "exited", "code": code, "run": str(run)}), flush=True)
    if code != 0:
        raise RuntimeError("Installed JVM exited unsuccessfully")


def source_path(value: str) -> Path:
    if not isinstance(value, str) or not value or any(char in value for char in ("\0", "\r", "\n")):
        raise ValueError("Missing observed code source")
    if value.startswith("jar:"):
        if value.count("!/") != 1:
            raise ValueError("Observed archive source must contain one JAR entry")
        archive, entry = value[4:].split("!/", 1)
        if not archive.startswith("file:") or "!" in archive or "!" in entry:
            raise ValueError("Observed archive source must be a single local JAR")
        decoded_entry = unquote(entry, errors="strict")
        if any(char in decoded_entry for char in ("!", "?", "#", "\0", "\r", "\n")):
            raise ValueError("Invalid observed JAR entry")
        safe_relative(decoded_entry)
        path = source_path(archive)
        if path.suffix.casefold() != ".jar":
            raise ValueError("Observed archive source is not a JAR")
        return path
    if value.startswith("file:"):
        parsed = urlparse(value)
        if parsed.netloc or parsed.query or parsed.fragment or re.search(r"%(?![0-9a-fA-F]{2})", parsed.path):
            raise ValueError("Observed file source must be an unambiguous local file URL")
        path = unquote(parsed.path, errors="strict")
        if re.match(r"^/[A-Za-z]:/", path):
            path = path[1:]
    else:
        if re.match(r"^[A-Za-z][A-Za-z0-9+.-]*:", value) and not re.match(r"^[A-Za-z]:[/\\]", value):
            raise ValueError("Observed source is not a local file")
        path = value
    if not Path(path).is_absolute() or any(char in path for char in ("\0", "\r", "\n")):
        raise ValueError("Observed source must be an absolute local path")
    return Path(path).resolve()


def validate_receipt(plan: dict, receipt: dict, target: dict) -> None:
    profile = capability_profile(plan.get("profile", "platform"))
    for key in ("runId", "scenario", "inputFingerprint"):
        if receipt.get(key) != plan[key]:
            raise ValueError(f"Probe receipt {key} differs from prepared inputs")
    if receipt.get("schema") != 1 or receipt.get("targetId") != target["id"] or receipt.get("platform") != plan["target"]:
        raise ValueError("Probe receipt target/schema differs")
    if receipt.get("status") != "passed" or receipt.get("errors") != []:
        raise ValueError("Probe did not report a complete pass")
    validate_receipt_platform(receipt, target)
    declarations = receipt.get("declarations", {})
    if declarations.get("mapping") != "SRG" or declarations.get("bootstrap") != plan["bootstrap"]:
        raise ValueError("Probe launch declaration mismatch")
    observed = receipt.get("observed", {})
    if observed.get("pid") != plan["launcherPid"] or source_path(observed.get("workingDirectory")) != Path(plan["gameDirectory"]).resolve():
        raise ValueError("Probe receipt belongs to a different process or game directory")
    if observed.get("deobfuscatedEnvironment") is not False:
        raise ValueError("Userdev/deobfuscated runtime cannot qualify installed artifacts")
    for record in plan["installedArtifacts"]:
        key = record["role"]
        if source_path(observed.get("codeSources", {}).get(key)) != Path(record["path"]).resolve():
            raise ValueError(f"Observed {key} code source is not the installed candidate")
        if source_path(observed.get("modSources", {}).get(key)) != Path(record["path"]).resolve():
            raise ValueError(f"Observed {key} mod source is not the installed candidate")
    if observed.get("extensions", []) != profile["extensions"]:
        raise ValueError("Actual fixture extensions differ from the selected capability")
    expected = COMMON_CHECKS | (CLIENT_CHECKS | set(profile["checks"]) if plan["scenario"] == "client" else SERVER_CHECKS)
    checks = receipt.get("checks")
    if not isinstance(checks, dict) or set(checks) != expected or any(not isinstance(row, dict) or row.get("passed") is not True for row in checks.values()):
        raise ValueError("Installed assertion inventory is incomplete or failed")
    if plan["scenario"] == "client":
        validate_client_graphics(receipt, target)
    if plan["scenario"] == "server" and receipt.get("lwjgl") is not None:
        raise ValueError("Dedicated-server receipt must not claim a client LWJGL observation")
    expected_captures = profile["screenshots"] if plan["scenario"] == "client" else []
    captures = receipt.get("screenshots")
    if not isinstance(captures, list) or len(captures) != len(expected_captures) or set(captures) != set(expected_captures):
        raise ValueError("Probe screenshot inventory differs from the required scenario")
    if receipt.get("fullPackQualified") is not False or receipt.get("humanVisualAcceptance") is not False:
        raise ValueError("Probe receipt overstates its qualification boundary")


def loaded_runtime_sources(plan: dict, receipt: dict, run: Path) -> dict:
    """Record actual loader/game sources, admitting only known inputs or owned generated files."""
    expected = {"cleanroom", "minecraftServer"} | ({"minecraftClient", "lwjgl"} if plan["scenario"] == "client" else set())
    observed = receipt["observed"]["codeSources"]
    known = {Path(record["path"]).resolve(): record for record in plan["classpath"]}
    result = {}
    for key in sorted(expected):
        path = source_path(observed.get(key))
        if path not in known and not path.is_relative_to(run):
            raise ValueError(f"Observed {key} originates outside admitted runtime inputs and owned bootstrap outputs")
        result[key] = describe(path)
    return result


def inspect_class_loads(path: Path, scenario: str) -> dict:
    """The log must prove both candidate entrypoints loaded, and server client isolation."""
    content = path.read_text(encoding="utf-8", errors="replace")
    classes = set(re.findall(r"\[class,load\]\s+(\S+)\s+source:", content))
    required = {"dev.orthlib.OrthLib", "dev.orthlib.verification.platform.PlatformProbeMod"}
    if not required <= classes:
        raise ValueError("Class-load log does not prove both candidate entrypoints loaded")
    if scenario == "server":
        forbidden = sorted(name for name in classes if name.startswith(("dev.orthlib.client.", "net.minecraft.client.",
            "org.lwjgl.opengl.", "com.cleanroommc.modularui.", "dev.orthlib.integration."))
            or name == "dev.orthlib.verification.platform.PlatformProbeClient")
        if forbidden:
            raise ValueError("Dedicated server loaded client or optional adapter classes: " + ", ".join(forbidden[:8]))
    return {**describe(path), "loadedClassCount": len(classes), "serverClientIsolation": scenario == "server"}


def inspect_native_loads(path: Path, plan: dict) -> dict:
    """Hash DLLs reported by the JVM's actual library loader, retaining unresolved names."""
    content = path.read_text(encoding="utf-8", errors="replace")
    names = sorted(set(re.findall(r"\[library\]\s+Loaded library (.+?), handle ", content)))
    observed, unresolved = [], []
    for name in names:
        library = Path(name)
        if library.is_absolute() and library.is_file() and library.suffix.casefold() == ".dll":
            observed.append(describe(library))
        else:
            unresolved.append(name)
    lwjgl = [record for record in observed if Path(record["path"]).name.casefold().startswith("lwjgl")]
    expected = {(Path(record["path"]).name.casefold(), record["sha256"]) for record in plan["runtimeInputs"]
                if Path(record["path"]).suffix.casefold() == ".dll"}
    if any((Path(record["path"]).name.casefold(), record["sha256"]) not in expected for record in lwjgl):
        raise ValueError("Loaded LWJGL native differs from prepared exact native inputs")
    # LWJGL may load OpenGL and other libraries through its own native LoadLibrary
    # path; HotSpot's library log proves the core JNI DLL, not every OS module.
    if plan["scenario"] == "client" and "lwjgl.dll" not in {
            Path(record["path"]).name.casefold() for record in lwjgl}:
        raise ValueError("Native load log does not prove the actual core LWJGL DLL identity")
    return {"log": describe(path), "loadedLibraries": observed, "unresolvedNames": unresolved,
            "lwjglNativeCount": len(lwjgl), "scope": "JVM-reported library loads; not a complete operating-system module inventory"}


def inspect_runtime_log(path: Path) -> dict:
    """A passing probe does not excuse an unhandled VM/linkage failure elsewhere."""
    content = path.read_text(encoding="utf-8", errors="replace")
    fatal = re.search(r'(?m)^(?:Exception in thread "[^"\r\n]+" |Caused by: )?java\.lang\.[A-Za-z]*Error\b'
                      r'|Exception in thread "[^"\r\n]+"|A fatal error has been detected by the Java Runtime'
                      r'|\[[^\]\r\n]*/FATAL\]', content)
    if fatal:
        raise ValueError("Runtime log contains an unhandled JVM error or fatal failure: " + fatal.group(0))
    return {**describe(path), "fatalFailureMarkers": 0}


def collect(args: argparse.Namespace) -> None:
    run = run_path(args.run_id)
    plan = read(run / "launch.json")
    if plan.get("state") != "exited" or plan.get("launcherExitCode") != 0:
        raise ValueError("Installed JVM did not exit successfully")
    verify_plan(run, plan, before_launch=False)
    receipt_path = run / "evidence/receipt.json"
    receipt = read(receipt_path)
    validate_receipt(plan, receipt, load_target(ROOT))
    observed_sources = loaded_runtime_sources(plan, receipt, run)
    class_loads = inspect_class_loads(Path(plan["gameDirectory"]) / "class-load.log", plan["scenario"])
    native_loads = inspect_native_loads(Path(plan["gameDirectory"]) / "native-libraries.log", plan)
    process_log = inspect_runtime_log(run / "process.log")
    screenshots = []
    for relative in receipt.get("screenshots", []):
        path = (run / "evidence" / safe_relative(relative)).resolve()
        if not path.is_relative_to(run / "evidence"):
            raise ValueError("Screenshot escapes run evidence")
        with path.open("rb") as stream:
            header = stream.read(24)
        if (len(header) != 24 or header[:8] != b"\x89PNG\r\n\x1a\n" or header[12:16] != b"IHDR"
                or not all(1 <= int.from_bytes(header[start:start + 4], "big") <= 16384 for start in (16, 20))):
            raise ValueError("Screenshot is not a bounded PNG image")
        screenshots.append(describe(path))
    result = {"schema": 1, "runId": run.name, "scenario": plan["scenario"], "profile": plan.get("profile", "platform"), "status": "passed",
              "collectedAtUtc": now(), "target": plan["target"], "inputFingerprint": plan["inputFingerprint"],
              "launch": describe(run / "launch.json"), "receipt": describe(receipt_path),
              "log": process_log, "sourceArchive": plan["sourceArchive"],
              "candidateArtifacts": plan["candidateArtifacts"], "installedArtifacts": plan["installedArtifacts"],
              "runtimeManifest": plan["runtimeManifest"], "runtimeInputCount": len(plan["runtimeInputs"]),
              "observedRuntimeSources": observed_sources, "classLoads": class_loads, "nativeLoads": native_loads,
              "assertions": len(receipt["checks"]), "screenshots": screenshots,
              "testedArtifactMapping": "Installed SRG artifacts via official Cleanroom Foundation bootstrap",
              "installableArtifactRuntimeQualified": True, "fullPackQualified": False,
              "humanVisualAcceptance": False, "physicalInput": False}
    write(run / "evidence/collection.json", result, exclusive=True)
    print(json.dumps({"status": "passed", "scenario": plan["scenario"], "collection": str(run / "evidence/collection.json")}))


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    cache = commands.add_parser("cache")
    cache.add_argument("--reference-manifest", type=Path, required=True)
    cache.set_defaults(action=cache_prepare)
    prep = commands.add_parser("prepare")
    prep.add_argument("run_id")
    prep.add_argument("--scenario", choices=("client", "server"), required=True)
    prep.add_argument("--profile", choices=("platform", "program", "rendering"), default="platform")
    prep.add_argument("--runtime", type=Path, required=True)
    prep.add_argument("--candidate", type=Path, required=True)
    prep.add_argument("--probe", type=Path, required=True)
    prep.add_argument("--java-home", type=Path)
    prep.add_argument("--timeout", type=int, default=600)
    prep.add_argument("--eula-authorization", help="Exact explicit user authorization for this OrthLib test server; never inferred")
    prep.set_defaults(action=prepare)
    for name, action in (("launch", launch), ("collect", collect)):
        command = commands.add_parser(name)
        command.add_argument("run_id")
        command.set_defaults(action=action)
    args = parser.parse_args()
    if args.command == "prepare" and not 60 <= args.timeout <= 1200:
        parser.error("Installed deadline must be between 60 and 1200 seconds")
    if args.command == "prepare" and args.eula_authorization and args.scenario != "server":
        parser.error("EULA authorization applies only to an explicit dedicated-server run")
    try:
        args.action(args)
    except (OSError, ValueError, KeyError, TypeError, RuntimeError, subprocess.SubprocessError, zipfile.BadZipFile) as error:
        parser.exit(1, f"Installed qualification rejected: {error}\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
