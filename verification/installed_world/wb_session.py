"""The world probe's server scenario as a Workbench driver session (wb play orthlib:world-probe --driver server).

Workbench builds the world-probe instance from its launch file, holds the GPU lease and runs this with the session's
variables: WB_INSTANCE (the instance's receipt, instance.json), WB_SESSION (the session folder, which holds
session.json) and WB_LAUNCH (the launch file). This driver

1. reads the Set the launch was resolved at (launch.json's set, under the set.home exports) for the platform target;
2. copies the instance's server into <session>/<run id>/server, without its world and what earlier games left, and
   writes the W0 fixture's server.properties there (level-type orthlib_world) beside an empty evidence folder;
3. starts the server from the receipt's command line with the platform and world probes' properties;
4. checks the platform receipt and the world receipt with the installed-world harness's own collector rules
   (runtime.validate_receipts and inspect_class_sources), and writes world-probe-result.json into the session folder;
5. prints ORTHLIB_WORLD_PROBE_RESULT scenario=server PASS, or FAIL with the reason, and exits 0 or 1.

The probes stop the server three ticks after it starts, so the driver needs no stop of its own. The fixture's world is
disposable: it lives in the run folder of this session and is never a retained save.
"""
from __future__ import annotations

import hashlib
import importlib.util
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import time

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
sys.path.insert(0, str(ROOT / "verification"))
import platform_target  # noqa: E402

INSTANCE_SCHEMA = "wb.lab.instance/1"
SESSION_SCHEMA = "wb.lab.session/1"
RESULT = "ORTHLIB_WORLD_PROBE_RESULT scenario=server"
PLACEHOLDER = re.compile(r"\{([a-z]+(?::[0-9]+)?)\}")
# Never copied from the instance's server: what earlier games left behind there (and its world, by level-name).
LEFT_BEHIND = {"logs", "crash-reports", "java-tmp", "world-probe"}
# What the game only reads, shared by hard link with the instance.
LINKED = ("libraries", "mods")
# The launch's members by the harness's roles: (project, artifact) -> role.
ROLES = {("orthlib", "mod"): "orthlib", ("orthlib", "platform-probe"): "probe", ("orthlib", "world-probe"): "worldProbe",
         ("orthlib", "cubature-adapter"): "adapter", ("cubature", "mod"): "cubature"}
TIMEOUT_SECONDS = 900


class DriverError(RuntimeError):
    pass


def read(path: Path) -> dict:
    return json.loads(Path(path).read_text(encoding="utf-8"))


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with open(path, "rb") as stream:
        for block in iter(lambda: stream.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def harness():
    """verification/installed_world/runtime.py, the manual harness whose collector rules this driver applies."""
    spec = importlib.util.spec_from_file_location("orthlib_installed_world_runtime", HERE / "runtime.py")
    if spec is None or spec.loader is None:
        raise DriverError("cannot load verification/installed_world/runtime.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def expand(argv: list, roots: dict) -> list:
    """A receipt's command line with its roots ({instance}, {jdk:N}, ...) filled in."""
    def one(match):
        if match.group(1) not in roots:
            raise DriverError("the receipt names {" + match.group(1) + "}, which this session does not fill")
        return str(roots[match.group(1)]).rstrip("/")
    return [PLACEHOLDER.sub(one, str(token)) for token in argv]


def level_name(properties: Path) -> str:
    found = re.findall(r"^level-name=(.*)$", properties.read_text(encoding="utf-8"), re.M)
    return found[-1].strip() if found else "world"


def copy_server(source: Path, target: Path) -> None:
    """The instance's server folder in ``target``: libraries and mods hard-linked, the rest copied, without its world
    and what earlier games left behind."""
    if target.exists():
        raise DriverError("the run's server folder exists already: " + str(target))
    skip = LEFT_BEHIND | {level_name(source / "server.properties")}
    for directory, folders, files in os.walk(source):
        here = Path(directory)
        relative = here.relative_to(source)
        if relative == Path("."):
            folders[:] = [name for name in folders if name not in skip]
        (target / relative).mkdir(parents=True, exist_ok=True)
        for name in files:
            made = target / relative / name
            if name.endswith(".jar") or (relative.parts and relative.parts[0] in LINKED):
                try:
                    os.link(here / name, made)
                    continue
                except OSError:
                    pass
            shutil.copy2(here / name, made)


def fixture_properties(port: int) -> str:
    """The W0 server fixture's server.properties (runtime.py prepare), on the session's loopback port."""
    return ("server-ip=127.0.0.1\nserver-port=" + str(port) + "\nonline-mode=false\nmax-players=1\n"
            "level-name=world\nlevel-seed=472026\nlevel-type=orthlib_world\nspawn-protection=0\nview-distance=2\n"
            "allow-nether=false\ngenerate-structures=false\nenable-rcon=false\nenable-query=false\n")


def set_document(launch: dict) -> tuple[Path, dict]:
    """The set.json of the Set the launch was resolved at, from the set.home exports Workbench keeps."""
    home = platform_target._gradle_property("set.home")
    if not home:
        raise DriverError("no set.home: Workbench's set exports are not configured on this machine (wb work sync)")
    folder = Path(home) / launch["set"]
    if not (folder / "set.json").is_file():
        raise DriverError(f"the Set {launch['set']} the launch was resolved at has no export at {folder}")
    return folder, read(folder / "set.json")


def owner_cubature(document: dict) -> dict:
    """The Cubature the scenario admits: the Set's hold for OrthLib (cubature:mod@orthlib) when there is one, else the
    Set's Cubature line, by SHA-256 and commit."""
    hold = (document.get("holds") or {}).get("cubature:mod@orthlib")
    if hold:
        return {"source": "hold cubature:mod@orthlib", "commit": hold["commit"], "sha256": hold["artifacts"]["mod"]["sha256"]}
    line = document["projects"]["cubature"]
    return {"source": "line cubature", "commit": line["commit"], "sha256": line["artifacts"]["mod"]["sha256"]}


def inspect_mods(world_harness, installed: list[dict], target: dict, document: dict) -> list[dict]:
    """Each installed JAR as the harness's prepare admits it (Java 26 classes, entrypoints, manifest platform), and
    Cubature by the SHA-256 the Set names for it."""
    version = next(line.split("=", 1)[1] for line in (ROOT / "gradle.properties").read_text().splitlines()
                   if line.startswith("mod_version="))
    owner = owner_cubature(document)
    rows = []
    for row in installed:
        if row["role"] == "cubature":
            if row["sha256"] != owner["sha256"]:
                raise DriverError(f"the installed Cubature is not the one the Set names ({owner['source']})")
            rows.append({**row, "admittedBy": owner["source"], "ownerCommit": owner["commit"]})
        else:
            world_harness.inspect_artifact(Path(row["path"]), row["role"], target, version)
            rows.append(row)
    return rows


def placed_mods(launch: dict, server: Path) -> list[dict]:
    """The harness's installed artifacts: each role's member, placed in the run's server mods by its SHA-256."""
    rows = {}
    for member in launch["members"]:
        role = ROLES.get((member["name"], member.get("artifact", "mod")))
        if role is None or member["side"] == "client":
            continue
        if role in rows:
            raise DriverError(f"the launch names two members for {role}")
        path = server / "mods" / member["file"]
        if not path.is_file() or sha256(path) != member["sha256"]:
            raise DriverError(f"{member['member']} is not in the run's server mods by its SHA-256")
        rows[role] = {"role": role, "member": member["member"], "commit": member.get("commit"), "path": str(path),
                      "sha256": member["sha256"], "file": member["file"]}
    missing = sorted(set(ROLES.values()) - set(rows))
    if missing:
        raise DriverError("the launch places no " + ", ".join(missing) + " on the server")
    placed = sorted(p.name for p in (server / "mods").glob("*.jar"))
    if placed != sorted(row["file"] for row in rows.values()):
        raise DriverError("the run's server mods hold other JARs than the five the scenario installs: " + ", ".join(placed))
    return [rows[role] for role in ("orthlib", "probe", "worldProbe", "adapter", "cubature")]


def properties(run_id: str, run: Path, target: dict, identity: dict, fingerprint: str) -> list[str]:
    """The probes' JVM properties, as runtime.py prepare gives them for the server scenario."""
    values = {"enabled": "true", "runId": run_id, "scenario": "server", "targetId": target["id"],
              "targetSha256": identity["sha256"], "output": str(run / "evidence"), "runRoot": str(run),
              "inputFingerprint": fingerprint, "mapping": "SRG", "bootstrap": "workbench-instance-server",
              "expectedJavaMajor": "26", "expectedJavaRuntime": target["java"]["runtimeVersion"],
              "expectedJavaVendor": target["java"]["vendor"], "expectedCleanroom": target["cleanroom"]["version"],
              "expectedLwjgl": target["lwjgl"]["version"], "exit": "true", "extensions": ""}
    return (["-Dorthlib.world.enabled=true", "-Dterminal.jline=false", "-Dterminal.ansi=false",
             "-Xlog:class+load=info:file=" + str(run / "evidence/class-load.log") + ":time,level,tags:filecount=0"]
            + ["-Dorthlib.platform." + key + "=" + value for key, value in values.items()])


def counters(world: dict) -> dict:
    """What the report quotes from the world receipt: the preparation's deltas and the storage's committed records."""
    observed = world.get("observed", {})
    before = observed.get("preparationCounters", {}).get("before", {})
    after = observed.get("preparationCounters", {}).get("after", {})
    storage = observed.get("storageCounters", {})
    return {"preparationCubes": observed.get("preparationCubes"),
            "delta": {name: after.get(name, 0) - before.get(name, 0) for name in sorted(after)},
            "committedRecords": storage.get("committedRecordsAfter", 0) - storage.get("committedRecordsBefore", 0),
            "committedByCodec": {name: value - storage.get("committedCodecBefore", {}).get(name, 0)
                                 for name, value in sorted(storage.get("committedCodecAfter", {}).items())},
            "storageCounters": storage, "storageFormat": observed.get("storageFormat")}


def judge(world_harness, plan: dict, code: int, evidence: Path, target: dict) -> dict:
    """Whether the run qualifies: the server exited 0, both receipts exist and pass the harness's collector rules, and
    the class-load log proves the installed sources. ``passed`` is True only when every step returned; any exception
    on the way, of whatever type, is the failure's reason, so a broken step can never read as a pass."""
    verdict = {"passed": False, "reason": None, "classSources": None}
    try:
        if code != 0:
            raise DriverError(f"the server exited with {code} (server-console.log)")
        platform = read(evidence / "receipt.json") if (evidence / "receipt.json").is_file() else None
        world = read(evidence / "world-receipt.json") if (evidence / "world-receipt.json").is_file() else None
        if platform is None or world is None:
            raise DriverError("the probes wrote no " + ("receipt.json" if platform is None else "world-receipt.json"))
        world_harness.validate_receipts(plan, platform, world, target)
        sources = world_harness.inspect_class_sources(evidence / "class-load.log", plan, platform, world)
    except Exception as failure:  # noqa: BLE001 - every failure fails closed, with its reason
        verdict["reason"] = f"{type(failure).__name__}: {failure}" if not isinstance(failure, DriverError) else str(failure)
        return verdict
    verdict.update(passed=True, classSources=sources)
    return verdict


def run_session(environ=os.environ) -> dict:
    """The session, and its world-probe-result.json in the session folder whatever fails: a failure before the
    receipts are judged (a refused input, a server that does not stop) is written there with its reason too."""
    folder = Path(environ["WB_SESSION"]) if environ.get("WB_SESSION") else None
    try:
        return _run_session(environ)
    except Exception as failure:  # noqa: BLE001 - written down, then reported as FAIL by main
        result = {"schema": 1, "session": folder.name if folder else None, "passed": False,
                  "reason": str(failure) if isinstance(failure, DriverError) else f"{type(failure).__name__}: {failure}"}
        if folder is not None and folder.is_dir():
            (folder / "world-probe-result.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
        return result


def _run_session(environ) -> dict:
    missing = [name for name in ("WB_INSTANCE", "WB_SESSION") if not environ.get(name)]
    if missing:
        raise DriverError("not in a driver session (no " + ", ".join(missing) + "): run it as wb play "
                          "orthlib:world-probe --driver server --desktop hidden")
    receipt_path, folder = Path(environ["WB_INSTANCE"]), Path(environ["WB_SESSION"])
    receipt, record = read(receipt_path), read(folder / "session.json")
    if receipt.get("schema") != INSTANCE_SCHEMA or record.get("schema") != SESSION_SCHEMA:
        raise DriverError("WB_INSTANCE or WB_SESSION is not a Workbench instance receipt or session record")
    if record["instance"]["receipt_sha256"] != sha256(receipt_path):
        raise DriverError("the session ran on another receipt than " + str(receipt_path))
    launch_path = Path(environ.get("WB_LAUNCH") or folder / "launch.json")
    if sha256(launch_path) != receipt["launch"]["sha256"]:
        raise DriverError("the launch file is not the one the instance was built from")
    launch = read(launch_path)

    set_folder, document = set_document(launch)
    os.environ["ORG_GRADLE_PROJECT_set.dir"] = str(set_folder)  # platform_target reads this Set, not the checkout's
    target = platform_target.check_target(platform_target.target_of(document))
    identity = platform_target.target_identity(ROOT, target)
    jdk_home = Path(record["jdk"]["home"])
    platform_target.verify_jdk(jdk_home, target)

    run_id = "w0-server-" + record["id"]
    run = folder / run_id
    instance = receipt_path.parent
    copy_server(instance / "server", run / "server")
    (run / "evidence").mkdir()
    (run / "server/java-tmp").mkdir(exist_ok=True)
    port = int(record["inputs"]["port"])
    (run / "server/server.properties").write_text(fixture_properties(port), encoding="utf-8")
    eula = run / "server/eula.txt"
    if not eula.is_file() or not re.search(r"^eula=true\s*$", eula.read_text(encoding="utf-8"), re.M):
        raise DriverError("the instance's server has no accepted EULA ([lab] eula in Workbench's configuration)")

    world_harness = harness()
    installed = inspect_mods(world_harness, placed_mods(launch, run / "server"), target, document)
    profile = world_harness.profile()
    fingerprint = hashlib.sha256(json.dumps({
        "launch": receipt["launch"]["sha256"], "receipt": record["instance"]["receipt_sha256"], "target": identity,
        "installed": [{key: row[key] for key in ("role", "sha256", "file")} for row in installed],
        "properties": hashlib.sha256((run / "server/server.properties").read_bytes()).hexdigest(),
        "profile": profile}, sort_keys=True, separators=(",", ":")).encode()).hexdigest()

    entry = receipt["server"]
    (major, _), = receipt["jdk"].items()
    roots = {"instance": run, f"jdk:{major}": jdk_home, "port": port}
    argv = expand(entry["command"], roots)
    # The receipts name the JVM's pid, which validate_receipts compares with the process started here: the server's
    # command must be the session JDK's java itself, not a shell or a launcher that starts it.
    if Path(argv[0]).resolve() != (jdk_home / "bin/java").resolve():
        raise DriverError("the receipt's server command does not start the session JDK's java directly: " + argv[0])
    at = int(entry["jvm_at"])
    argv[at:at] = properties(run_id, run, target, identity, fingerprint)
    cwd = Path(expand([entry["cwd"]], roots)[0])
    (run / "java.args").write_text("\n".join(argv) + "\n", encoding="utf-8")

    started = time.monotonic()
    with open(run / "server-console.log", "wb") as console:
        process = subprocess.Popen(argv, cwd=cwd, stdin=subprocess.DEVNULL, stdout=console, stderr=subprocess.STDOUT)
        try:
            code = process.wait(timeout=TIMEOUT_SECONDS)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait()
            raise DriverError(f"the server did not stop within {TIMEOUT_SECONDS} s (server-console.log)")
    seconds = round(time.monotonic() - started, 1)
    evidence = run / "evidence"
    platform = read(evidence / "receipt.json") if (evidence / "receipt.json").is_file() else None
    world = read(evidence / "world-receipt.json") if (evidence / "world-receipt.json").is_file() else None
    plan = {"scenario": "server", "runId": run_id, "inputFingerprint": fingerprint, "target": identity,
            "acceptanceProfile": profile, "installedArtifacts": installed, "launcherPid": process.pid,
            "gameDirectory": str(run / "server"), "bootstrap": "workbench-instance-server"}
    result = {"schema": 1, "session": record["id"], "runId": run_id, "run": str(run), "set": launch["set"],
              "commit": launch["commit"], "target": identity, "exitCode": code, "seconds": seconds,
              "installed": installed, "inputFingerprint": fingerprint,
              "worldStatus": world and world.get("status"), "platformStatus": platform and platform.get("status"),
              "worldChecks": world and {k: v.get("passed") for k, v in world.get("checks", {}).items()},
              "worldErrors": world and world.get("errors"), "platformErrors": platform and platform.get("errors"),
              "counters": None, "passed": False, "reason": None}
    result.update(judge(world_harness, plan, code, evidence, target))
    try:
        result["counters"] = counters(world) if isinstance(world, dict) else None
    except (AttributeError, TypeError):  # a malformed receipt: judge has already failed it
        result["counters"] = None
    (folder / "world-probe-result.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    return result


def main() -> int:
    result = run_session()
    if not result["passed"]:
        print(RESULT + " FAIL " + result["reason"], flush=True)
        return 1
    c = result["counters"]
    print(f"orthlib world probe: {len(result['worldChecks'])} world checks passed in {result['seconds']} s; "
          f"{c['preparationCubes']} cubes, generated {c['delta']['generateCube']}, reads {c['delta']['storageReads']}, "
          f"misses {c['delta']['storageReadMisses']}, committed {c['committedRecords']} {c['committedByCodec']}", flush=True)
    print(RESULT + " PASS", flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
