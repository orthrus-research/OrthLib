"""Disassemble selected pinned dependency methods using the locked JDK; executes no owner class.

The JAR is Riven d6407939's pinned Cubature c3e240d1 build, passed in with --artifacts (default
.local/owner-qualification/cubature-c3e240d) and accepted only by its SHA-256; the JDK is the platform JDK
(platform_target.java_home). --check regenerates the record and compares it with the committed one.
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path
import re
import subprocess
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "verification"))
from platform_target import load_target, resolve_jdk  # noqa: E402
from repositories import ROOT, hashed_input, refuse_machine_paths  # noqa: E402

PIN = {"repository": "orthrus-research/Riven", "commit": "d6407939ed94940d8d180822edd868915793bd83",
       "path": "dev/pins/Cubature-cleanroom.jar",
       "sha256": "a8709af51acbd5f1b8d8d17f2e22e2563906d3ded190c6e9eeab54f4846bab18"}
OUTPUT = Path(__file__).with_name("cubature-bytecode-20261111.json")
METHODS = {
    "io.github.opencubicchunks.cubicchunks.core.server.CubeProviderServer": {"getLoadedCube"},
    "io.github.opencubicchunks.cubicchunks.core.client.CubeProviderClient": {"getLoadedCube", "getCube"},
    "io.github.opencubicchunks.cubicchunks.core.world.cube.Cube": {
        "getBlockState", "containsBlockPos", "isCubeLoaded", "getX", "getY", "getZ"},
    "io.github.opencubicchunks.cubicchunks.core.world.cube.BlankCube": {"containsBlockPos", "getBlockState"},
    "io.github.opencubicchunks.cubicchunks.api.util.XYZMap": {"get", "getPointerIndex", "getNextPointerIndex"},
    "io.github.opencubicchunks.cubicchunks.api.util.CubePos": {"getX", "getY", "getZ"},
    "io.github.opencubicchunks.cubicchunks.api.util.Coords": {"blockToCube", "blockToLocal"},
    "io.github.opencubicchunks.cubicchunks.core.world.RandomTickListeners": {"add", "remove", "admit", "draw"},
}


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--artifacts", type=Path, default=ROOT / ".local/owner-qualification/cubature-c3e240d")
    parser.add_argument("--java-home", type=Path, help="the platform JDK (default $ORTHLIB_JAVA_HOME, else $JAVA_HOME)")
    parser.add_argument("--check", action="store_true", help="compare with the committed record instead of writing")
    args = parser.parse_args()
    target = load_target(ROOT)
    jdk = resolve_jdk(target, args.java_home)
    javap = Path(jdk["home"]) / "bin" / "javap"
    artifact = hashed_input(args.artifacts, Path(PIN["path"]).name, PIN["sha256"])
    excerpts = []
    header = re.compile(r"^  (?:public|protected|private|static).*\(.*\).*;$")
    for owner, methods in METHODS.items():
        lines = subprocess.check_output([str(javap), "-classpath", str(artifact), "-c", "-p", owner], text=True).splitlines()
        starts = [index for index, line in enumerate(lines) if header.match(line)]
        for offset, start in enumerate(starts):
            name = lines[start].split("(", 1)[0].rsplit(" ", 1)[-1]
            if name not in methods:
                continue
            end = starts[offset + 1] if offset + 1 < len(starts) else len(lines) - 1
            excerpts.append({"owner": owner, "signature": lines[start].strip(),
                             "disassembly": "\n".join(lines[start:end]).rstrip()})
        found = {entry["signature"].split("(", 1)[0].rsplit(" ", 1)[-1] for entry in excerpts if entry["owner"] == owner}
        assert found == methods, (owner, found, methods)
    record = {"schema": 2, "artifact": PIN, "tool": "javap",
              "jdk": {"runtimeVersion": jdk["properties"]["java.runtime.version"], "vendor": jdk["properties"]["java.vendor"]},
              "scope": "Selected installed owner methods; static disassembly is not native execution evidence",
              "methods": excerpts}
    text = refuse_machine_paths(json.dumps(record, indent=2) + "\n")
    if args.check:
        same = json.loads(OUTPUT.read_text(encoding="utf-8")) == record
        print(json.dumps({"matchesCommittedRecord": same}))
        return 0 if same else 1
    OUTPUT.write_text(text, encoding="utf-8", newline="\n")
    print(json.dumps({"output": OUTPUT.relative_to(ROOT).as_posix(), "selectedMethods": len(excerpts), "sha256": PIN["sha256"]}))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
