"""The challenge probe's scenario as a Workbench driver session (wb play orthlib:challenge-probe --driver server).

It copies the instance's server into <session>/challenge, writes the pack file with the reference half mask and one entry for items, energy and
fluid, starts the
server from the receipt's command line, and judges challenge-probe.json, which the probe writes before it stops the
server. It prints ORTHLIB_CHALLENGE_PROBE_RESULT PASS, or FAIL with the reason, and exits 0 or 1.
"""
from __future__ import annotations

import importlib.util
import json
import os
from pathlib import Path
import re
import subprocess
import sys

WORLD_DRIVER = Path(__file__).resolve().parents[1] / "installed_world/wb_session.py"
RESULT = "ORTHLIB_CHALLENGE_PROBE_RESULT"
TIMEOUT_SECONDS = 900
ANSWERS = {"version": 1, "answers": [
    {"item": "orthlib_challenge_probe:air_mask", "meta": "any", "where": ["head"], "challenge": "orthlib:air",
     "share": 0.5, "spend": {"durability": 1, "everyTicks": 1}},
    {"item": "orthlib_challenge_probe:air_filter", "meta": "any", "where": ["inventory"], "challenge": "orthlib:air",
     "share": 1, "spend": {"items": 1, "everyTicks": 600}},
    {"item": "orthlib_challenge_probe:air_cell", "meta": "any", "where": ["chest"], "challenge": "orthlib:air",
     "share": 1, "spend": {"energy": 1, "everyTicks": 1}},
    {"item": "orthlib_challenge_probe:air_tank", "meta": "any", "where": ["legs"], "challenge": "orthlib:air",
     "share": 1, "spend": {"fluid": "water", "amount": 1, "everyTicks": 1}}]}


def world_driver():
    """The world probe's driver, for the steps the two share: reading the receipt and copying the server."""
    spec = importlib.util.spec_from_file_location("orthlib_world_probe_session", WORLD_DRIVER)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def properties(port: int) -> str:
    return ("server-ip=127.0.0.1\nserver-port=" + str(port) + "\nonline-mode=false\nmax-players=1\nlevel-name=world\n"
            "level-type=FLAT\ngenerate-structures=false\nspawn-protection=0\nview-distance=3\nallow-nether=true\n"
            "spawn-monsters=false\n")


def judge(code: int, output: Path) -> dict:
    """The probe's own result, failed when the server did not end well or a check is missing or failed."""
    if not output.is_file():
        raise RuntimeError(f"the probe wrote no result; the server exited with {code} (server-console.log)")
    result = json.loads(output.read_text(encoding="utf-8"))
    failed = [name for name, check in result["checks"].items() if check["passed"] is not True]
    if code != 0:
        raise RuntimeError(f"the server exited with {code} (server-console.log)")
    if failed or result["passed"] is not True or not result["checks"]:
        raise RuntimeError("failed: " + "; ".join(f"{name} ({result['checks'][name]['seen']})" for name in failed))
    return result


def run_session(environ=os.environ) -> dict:
    shared = world_driver()
    receipt_path, folder = Path(environ["WB_INSTANCE"]), Path(environ["WB_SESSION"])
    receipt, record = shared.read(receipt_path), shared.read(folder / "session.json")
    if record["instance"]["receipt_sha256"] != shared.sha256(receipt_path):
        raise RuntimeError("the session ran on another receipt than " + str(receipt_path))
    run = folder / "challenge"
    run.mkdir()
    shared.copy_server(receipt_path.parent / "server", run / "server")
    server, port = run / "server", int(record["inputs"]["port"])
    (server / "java-tmp").mkdir(exist_ok=True)
    (server / "server.properties").write_text(properties(port), encoding="utf-8")
    eula = server / "eula.txt"
    if not eula.is_file() or not re.search(r"^eula=true\s*$", eula.read_text(encoding="utf-8"), re.M):
        raise RuntimeError("the instance's server has no accepted EULA")
    answers = server / "config/orthlib/challenge-answers.json"
    answers.parent.mkdir(parents=True, exist_ok=True)
    answers.write_text(json.dumps(ANSWERS), encoding="utf-8")

    entry = receipt["server"]
    (major, _), = receipt["jdk"].items()
    roots = {"instance": run, f"jdk:{major}": Path(record["jdk"]["home"]), "port": port}
    argv = shared.expand(entry["command"], roots)
    at, output = int(entry["jvm_at"]), folder / "challenge-probe.json"
    argv[at:at] = ["-Dorthlib.challengeProbe.out=" + str(output), "-Dterminal.jline=false", "-Dterminal.ansi=false"]
    with open(run / "server-console.log", "wb") as console:
        process = subprocess.Popen(argv, cwd=shared.expand([entry["cwd"]], roots)[0], stdin=subprocess.DEVNULL,
                                   stdout=console, stderr=subprocess.STDOUT)
        try:
            code = process.wait(timeout=TIMEOUT_SECONDS)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait()
            raise RuntimeError(f"the server did not stop within {TIMEOUT_SECONDS} s (server-console.log)")
    return judge(code, output)


def main() -> int:
    try:
        result = run_session()
    except Exception as failure:  # noqa: BLE001 - every failure is a FAIL with its reason
        print(f"{RESULT} FAIL {type(failure).__name__}: {failure}", flush=True)
        return 1
    print(f"{len(result['checks'])} checks passed; {json.dumps(result['measured'])}", flush=True)
    print(RESULT + " PASS", flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
