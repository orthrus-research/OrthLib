"""Disassemble selected pinned dependency methods using the locked JDK; executes no owner class."""
from __future__ import annotations

import hashlib
import json
from pathlib import Path
import re
import subprocess


ROOT = Path(__file__).resolve().parents[2]
ARTIFACT = ROOT / ".local/owner-qualification/cubature-70ed8b1/Cubature-cleanroom.jar"
METHODS = {
    "io.github.opencubicchunks.cubicchunks.core.server.CubeProviderServer": {"getLoadedCube"},
    "io.github.opencubicchunks.cubicchunks.core.client.CubeProviderClient": {"getLoadedCube", "getCube"},
    "io.github.opencubicchunks.cubicchunks.core.world.cube.Cube": {
        "getBlockState", "containsBlockPos", "isCubeLoaded", "getX", "getY", "getZ"},
    "io.github.opencubicchunks.cubicchunks.core.world.cube.BlankCube": {"containsBlockPos", "getBlockState"},
    "io.github.opencubicchunks.cubicchunks.api.util.XYZMap": {"get", "getPointerIndex", "getNextPointerIndex"},
    "io.github.opencubicchunks.cubicchunks.api.util.CubePos": {"getX", "getY", "getZ"},
    "io.github.opencubicchunks.cubicchunks.api.util.Coords": {"blockToCube", "blockToLocal"},
}


def main() -> None:
    target = json.loads((ROOT / "verification/platform.json").read_text())
    java_home = Path(target["java"]["defaultHome"])
    version = subprocess.run([str(java_home / "bin/java.exe"), "-version"], capture_output=True, text=True, check=True).stderr
    assert target["java"]["runtimeVersion"] in version, version
    assert "Temurin" in version, version
    sha = hashlib.sha256(ARTIFACT.read_bytes()).hexdigest()
    assert sha == "8d8d56b1e04f957488f50c9c68d6952f01a04531c94c662a0f1742f83939a826"
    excerpts = []
    header = re.compile(r"^  (?:public|protected|private|static).*\(.*\).*;$")
    for owner, methods in METHODS.items():
        output = subprocess.check_output([str(java_home / "bin/javap.exe"), "-classpath", str(ARTIFACT), "-c", "-p", owner], text=True)
        lines = output.splitlines()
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
    destination = Path(__file__).with_name("cubature-bytecode-20261106.json")
    destination.write_text(json.dumps({"schema": 1, "artifact": ARTIFACT.as_posix(), "sha256": sha,
        "tool": str(java_home / "bin/javap.exe"), "javaVersion": version,
        "scope": "Selected installed owner methods; static disassembly is not native execution evidence",
        "methods": excerpts}, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"output": destination.as_posix(), "selectedMethods": len(excerpts), "sha256": sha}))


if __name__ == "__main__":
    main()
